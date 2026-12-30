package vn.sunvibe.listing.core.application.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vn.sunvibe.listing.core.application.command.PhotoArrangeCommand;
import vn.sunvibe.listing.core.application.command.PhotoContentCommand;
import vn.sunvibe.listing.core.application.command.PhotoCreateCommand;
import vn.sunvibe.listing.core.application.command.PhotoRemoveCommand;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException.Reason;
import vn.sunvibe.listing.core.application.exception.ListingRefusedException;
import vn.sunvibe.listing.core.application.exception.PhotoRateLimitedException;
import vn.sunvibe.listing.core.application.exception.PhotoRequestMalformedException;
import vn.sunvibe.listing.core.application.query.ListingPhotoView;
import vn.sunvibe.listing.core.application.query.PhotoContentResult;
import vn.sunvibe.listing.core.application.query.PhotoCreateResult;
import vn.sunvibe.listing.core.application.shared.ListingPhotoDuplicates;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings;
import vn.sunvibe.listing.core.application.shared.PhotoContentHeaders.ContentHeaders;
import vn.sunvibe.listing.core.application.shared.PhotoIntakeGate;
import vn.sunvibe.listing.core.application.shared.external.account.PhotographerDirectoryPort;
import vn.sunvibe.listing.core.application.shared.external.account.StaffDirectoryPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingAnswerFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoCommandUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.exception.ListingChangedException;
import vn.sunvibe.listing.core.domain.exception.PhotoDetailsException;
import vn.sunvibe.listing.core.domain.exception.RevisionStateException;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RevisionContent;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.PhotoArrangement;
import vn.sunvibe.listing.core.domain.model.photo.PhotoViolation;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.domain.policy.listing.ListingAccessPolicy;
import vn.sunvibe.listing.core.domain.policy.photo.ListingPhotoRules;
import vn.sunvibe.listing.core.domain.policy.photo.PhotoPermissionPolicy;
import vn.sunvibe.listing.core.domain.policy.photo.RevisionPhotoPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoJobDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.time.AppClock;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Use Case Implementation - the commands on a Draft's photos (listing-publish US-3, BR-5; E06-S11 spec 4.2 to 4.4, 5.5;
 * E06-S12 spec 3.5, 5.5; E06-S13 spec 4.1, 4.5, 5.7). One short {@link CommandTransaction} each, READ COMMITTED; none is
 * open while bytes come.
 *
 * <p>Lock order: the listing's row, then E05's agreement row, then the uploader (a create, a claim) or the content's hash
 * (a receipt), behind which nothing is waited for. A photo does not move the listing's data version, so the row lock
 * alone orders these commands and the submission: whatever is decided about the revision and its photos is read after the
 * lock, and a create or a receipt that waited behind a submission finds the revision no longer a Draft.
 */
@Service
@RequiredArgsConstructor
public class ListingPhotoCommandService implements ListingPhotoCommandUseCase {

    /** listing-publish E06-S11 spec 4.2 row 15: the photo records one uploader creates in a rolling hour. */
    static final int RECORDS_PER_HOUR = 60;
    /** listing-publish E06-S11 spec 4.3 row 15: the content uploads one uploader runs at a time. */
    static final int BODIES_PER_UPLOADER = 3;

    private static final Duration HOUR = Duration.ofHours(1);
    private static final Pattern ID = Pattern.compile("^[0-9A-Z]{26}$");

    private final ListingDomainRepository listings;
    private final ListingPhotoDomainRepository photos;
    private final ListingPhotoJobDomainRepository jobs;
    private final ListingPhotoDuplicates duplicates;
    private final AdvertisingRightPort rights;
    private final PhotographerDirectoryPort photographers;
    private final StaffDirectoryPort staff;
    private final IdGenerator<String> ids;
    private final ListingPhotoSettings settings;
    private final PhotoIntakeGate gate;
    private final CommandTransaction transaction;
    private final LockWaitPort lockWaits;

    @Override
    public PhotoCreateResult create(PhotoCreateCommand command, ListingViewer viewer) {
        return transaction.run("listing photo record", () -> createInTransaction(command, viewer));
    }

    private PhotoCreateResult createInTransaction(PhotoCreateCommand command, ListingViewer viewer) {
        Instant now = now();
        if (!settings.uploadEnabled()) {
            throw refused(Reason.MEDIA_UPLOAD_DISABLED);
        }
        requireWellFormed(command.listingId());
        int revisionNo = requireNumber(command.revisionNoOrNull());
        LockedListing listing = lockForDrafting(command.listingId(), viewer, now);
        requireDraft(listing, revision(listing, revisionNo));
        String caption = RevisionContent.normalized(command.captionOrNull());
        Optional<ListingPhoto> earlier = photos.findByUploadKey(viewer.userId(), command.uploadKey());
        if (earlier.isPresent()) {
            return replay(earlier.get(), command, caption, revisionNo, now);
        }
        requireIntakeOpen(now);
        requirePermission(listing.row(), command.spaceLabel(), now);
        // listing-publish US-3 AC-4, BR-5: at most 20 photos per revision, counted under the row lock
        if (photos.countLive(command.listingId(), revisionNo, now) >= ListingPhotoRules.MAX_PHOTOS) {
            throw refused(Reason.PHOTO_LIMIT_REACHED);
        }
        List<PhotoViolation> violations = ListingPhotoRules.violations(command.capturedOn(),
                photographers.isActiveStaff(command.photographerId()), caption, FreshnessPolicy.today(now));
        if (!violations.isEmpty()) {
            throw new PhotoDetailsException(violations);
        }
        // the Sale learns it before the upload; the receipt asks again, behind the content's lock
        requireNoDuplicate(listing.row(), command.contentSha256());
        requireRecordLeft(viewer.userId(), now);
        ListingPhoto photo = ListingPhoto.create(ids.generateId(), command.listingId(), viewer.userId(),
                command.uploadKey(), command.photographerId(), command.capturedOn(), command.spaceLabel(), caption,
                command.takenAtUnit(), command.unitUnoccupied(), command.takenWhilePermitted(), command.sizeBytes(),
                command.contentSha256(), now);
        RevisionPhotoEntry entry = RevisionPhotoEntry.added(command.listingId(), revisionNo, photo.id(), now);
        // no history row: the photo joins visibly when its bytes are received (E06-S11 spec 3.2)
        photos.insert(photo, entry);
        return new PhotoCreateResult(viewOf(photo, entry, now), false);
    }

    @Override
    public void remove(PhotoRemoveCommand command, ListingViewer viewer) {
        transaction.run("listing photo removal", () -> {
            removeInTransaction(command, viewer);
            return null;
        });
    }

    private void removeInTransaction(PhotoRemoveCommand command, ListingViewer viewer) {
        Instant now = now();
        requireWellFormed(command.listingId());
        requireWellFormed(command.photoId());
        int revisionNo = requireNumber(command.revisionNoOrNull());
        LockedListing listing = lockForDrafting(command.listingId(), viewer, now);
        ListingRevision revision = revision(listing, revisionNo);
        photos.findMembership(command.listingId(), revisionNo, command.photoId())
                .filter(entry -> !entry.removed())
                .orElseThrow(ListingNotFoundException::new);
        ListingPhoto photo = photos.findInListing(command.listingId(), command.photoId())
                .orElseThrow(ListingNotFoundException::new);
        requireDraft(listing, revision);
        if (photo.hasLiveClaim(now)) {
            throw refused(Reason.MEDIA_UPLOAD_IN_PROGRESS);
        }
        // listing BR-3: only a photo that joined visibly leaves a row, whatever its processing made of it (E06-S11 spec
        // 3.3, E06-S12 spec 3.6)
        ListingHistoryEntry entryOrNull = photo.hasContent()
                ? history(ListingHistoryAction.PHOTO_REMOVED, revisionNo, viewer, now) : null;
        if (!photos.markRemoved(command.listingId(), revisionNo, photo.id(), viewer.userId(), now, entryOrNull)) {
            throw new ListingNotFoundException();
        }
        if (command.breaksRules()) {
            // listing-publish BR-5: false for a photo without bytes or with an earlier mark, and it is removed all the same
            photos.bar(photo.id(), viewer.userId(), now);
        }
    }

    @Override
    public void arrange(PhotoArrangeCommand command, ListingViewer viewer) {
        transaction.run("listing photo arrangement", () -> {
            arrangeInTransaction(command, viewer);
            return null;
        });
    }

    private void arrangeInTransaction(PhotoArrangeCommand command, ListingViewer viewer) {
        Instant now = now();
        requireWellFormed(command.listingId());
        int revisionNo = requireNumber(command.revisionNoOrNull());
        LockedListing listing = lockForDrafting(command.listingId(), viewer, now);
        ListingRevision revision = revision(listing, revisionNo);
        requireDraft(listing, revision);
        List<ListingPhotoDomainRepository.Member> members = photos.findMembers(command.listingId(), revisionNo).stream()
                .filter(member -> RevisionPhotoPolicy.belongs(revision.status(), member.photo(), now))
                .toList();
        PhotoArrangement stored = new PhotoArrangement(members.stream().map(member -> member.photo().id()).toList(),
                members.stream().filter(member -> member.entry().cover()).map(member -> member.photo().id()).findFirst()
                        .orElse(null));
        PhotoArrangement asked = command.arrangement();
        // a photo came or went since the Sale read the list: they decide again, with the photos there are now
        if (!Set.copyOf(asked.photoIds()).equals(Set.copyOf(stored.photoIds()))) {
            throw refused(Reason.PHOTO_LIST_CHANGED);
        }
        if (asked.equals(stored)) {
            return;
        }
        // listing BR-3, listing-publish US-4 AC-4: the row makes the Sale an author of the revision
        photos.arrange(command.listingId(), revisionNo, asked,
                history(ListingHistoryAction.PHOTOS_ARRANGED, revisionNo, viewer, now));
    }

    @Override
    public ContentClaim claimContent(PhotoContentCommand command, ContentHeaders declared, ListingViewer viewer) {
        return transaction.run("listing photo upload start",
                () -> claimContentInTransaction(command, declared, viewer));
    }

    private ContentClaim claimContentInTransaction(PhotoContentCommand command, ContentHeaders declared,
                                                   ListingViewer viewer) {
        Instant now = now();
        UploadedPhoto uploaded = lockForUpload(command, viewer, now);
        ListingPhoto photo = uploaded.photo();
        if (photo.hasContent()) {
            throw refused(Reason.MEDIA_CONTENT_ALREADY_RECEIVED);
        }
        if (photo.isPastDeadline(now)) {
            throw refused(Reason.MEDIA_UPLOAD_EXPIRED);
        }
        if (photo.hasLiveClaim(now)) {
            throw refused(Reason.MEDIA_UPLOAD_IN_PROGRESS);
        }
        requireIntakeOpen(now);
        // the bytes announced are the file recorded: its label, date and statements are about that file
        if (declared.length() != photo.sizeBytes()) {
            throw new PhotoRequestMalformedException("Content-Length", false);
        }
        if (!declared.sha256Hex().equals(photo.contentSha256())) {
            throw new PhotoRequestMalformedException("Content-Digest", false);
        }
        requirePermission(uploaded.listing().row(), photo.spaceLabel(), now);
        requireBodyLeft(viewer.userId(), now);
        String token = ids.generateId();
        photo.claim(token, now);
        if (!photos.claim(photo.id(), token, now, photo.claimedUntilOrNull())) {
            throw refused(Reason.MEDIA_UPLOAD_IN_PROGRESS);
        }
        return new ContentClaim(photo.id(), token, now.plus(ListingPhotoSettings.BODY_TIME));
    }

    @Override
    public PhotoContentResult commitContent(PhotoContentCommand command, String token, String quarantineKey,
                                            Instant receivedAt, ListingViewer viewer) {
        return transaction.run("listing photo receipt",
                () -> commitContentInTransaction(command, token, quarantineKey, receivedAt, viewer));
    }

    private PhotoContentResult commitContentInTransaction(PhotoContentCommand command, String token,
                                                          String quarantineKey, Instant receivedAt,
                                                          ListingViewer viewer) {
        // E05-S12 spec S12-D10: every question E05 is asked in one request carries the same instant
        Instant now = now();
        UploadedPhoto uploaded = lockForUpload(command, viewer, now);
        ListingPhoto photo = uploaded.photo();
        // another upload replaced a claim that ended while these bytes came: the photo is that one's now
        if (!photo.holdsClaim(token)) {
            throw refused(Reason.MEDIA_UPLOAD_IN_PROGRESS);
        }
        // the intake may have been paused while the bytes came
        requireIntakeOpen(now());
        requirePermission(uploaded.listing().row(), photo.spaceLabel(), now);
        // listing-publish US-3 AC-2: the capture date is counted from the day the photo arrives; the photographer and
        // the caption were checked at the create
        List<PhotoViolation> violations = ListingPhotoRules.violations(photo.capturedOn(), true, null,
                FreshnessPolicy.today(receivedAt));
        if (!violations.isEmpty()) {
            throw new PhotoDetailsException(violations);
        }
        // two receipts of one file for two properties take turns, and the second reads the first's photo
        lockWaits.boundWait();
        photos.lockContent(photo.contentSha256());
        requireNoDuplicate(uploaded.listing().row(), photo.contentSha256());
        photo.receive(token, receivedAt, quarantineKey);
        // listing BR-3, listing-publish US-4 AC-4: the row makes the uploader an author of the revision
        ListingHistoryEntry entry = history(ListingHistoryAction.PHOTO_ADDED, uploaded.membership().revisionNo(),
                viewer, receivedAt);
        if (!photos.markReceived(photo.listingId(), photo.id(), token, receivedAt, quarantineKey, entry)) {
            throw refused(Reason.MEDIA_UPLOAD_IN_PROGRESS);
        }
        // with the receipt or not at all, whether processing is on or off (E06-S12 spec 3.2)
        jobs.enqueue(photo.id(), photo.uploadedBy(), receivedAt);
        return new PhotoContentResult(viewOf(photo, uploaded.membership(), now()));
    }

    @Override
    public void releaseContentClaim(String photoId, String token) {
        transaction.run("listing photo claim release", () -> {
            releaseContentClaimInTransaction(photoId, token);
            return null;
        });
    }

    private void releaseContentClaimInTransaction(String photoId, String token) {
        photos.release(photoId, token);
    }

    @Override
    public boolean settleContentClaim(String listingId, String photoId, String token, String quarantineKey) {
        return transaction.run("listing photo claim settlement",
                () -> settleContentClaimInTransaction(listingId, photoId, token, quarantineKey));
    }

    private boolean settleContentClaimInTransaction(String listingId, String photoId, String token,
                                                    String quarantineKey) {
        // a commit still on its way holds this lock, so the photo is read as that commit leaves it
        if (listings.lockRow(listingId).isEmpty()) {
            return false;
        }
        Optional<ListingPhoto> photo = photos.findInListing(listingId, photoId);
        if (photo.isEmpty()) {
            return false;
        }
        if (quarantineKey.equals(photo.get().quarantineKeyOrNull())) {
            return true;
        }
        photos.release(photoId, token);
        return false;
    }

    /**
     * E06-S11 spec 4.2 check 10: the same request answers the photo it recorded, while that is still one of the
     * revision's live photos; any other use of the key is refused.
     */
    private PhotoCreateResult replay(ListingPhoto photo, PhotoCreateCommand command, String captionOrNull,
                                     int revisionNo, Instant now) {
        boolean same = photo.sameRequest(command.listingId(), command.photographerId(), command.capturedOn(),
                command.spaceLabel(), captionOrNull, command.takenAtUnit(), command.unitUnoccupied(),
                command.takenWhilePermitted(), command.sizeBytes(), command.contentSha256());
        RevisionPhotoEntry entry = photos.findMembership(command.listingId(), revisionNo, photo.id())
                .filter(found -> same && !found.removed() && photo.isLive(now))
                .orElseThrow(() -> refused(Reason.IDEMPOTENCY_KEY_REUSED));
        return new PhotoCreateResult(viewOf(photo, entry, now), true);
    }

    /**
     * The listing's row lock, then the scope of every photo command. A malformed id was refused before, and an unknown
     * listing is refused without waiting. When another command moved the row while this one waited, the row is read
     * again.
     *
     * <p>The agreement's standing names the caller as the assignee (a standing E05 no longer returns names nobody). It is
     * read once and only behind the lock (E06-S12 spec 5.5): the lead's assignee is a managed entity of acquisition, so a
     * read before the wait would be answered again after it, with the assignee of before. When the row is gone, the
     * standing of the agreement the first read named still says who asks. The archived check waits for the command's own
     * "not found" ({@link #requireDraft}), except when there is no row left to read.
     */
    private LockedListing lockForDrafting(String listingId, ListingViewer viewer, Instant now) {
        ListingRow read = listings.findRow(listingId).orElseThrow(ListingNotFoundException::new);
        Optional<Long> locked = listings.lockRow(listingId);
        ListingRow row = locked.isEmpty() || locked.get() == read.rowVersion() ? read
                : listings.findRow(listingId).orElseThrow(ListingChangedException::new);
        // listing BR-16, listing-publish section 2: only the SALE or SALE_LEADER who holds the basis lead now drafts;
        // anyone else in those roles reads "not found" (listing BR-5)
        AgreementStandingFacts standing = rights.standings(List.of(row.agreementId()), now).stream()
                .filter(found -> row.agreementId().equals(found.agreementId()))
                .findFirst()
                .filter(found -> ListingAccessPolicy.mayDraft(viewer.expandedAuthorities(), viewer.userId(),
                        found.basisLeadAssigneeIdOrNull()))
                .orElseThrow(ListingNotFoundException::new);
        if (locked.isEmpty()) {
            requireNotArchived(row, standing.ended());
            throw new ListingChangedException();
        }
        return new LockedListing(row, standing.ended());
    }

    /**
     * {@link #lockForDrafting}, then the photo of a content upload: the caller's own, still in the revision it was
     * recorded for, and that revision a Draft (E06-S11 spec 4.3 rows 8 and 9).
     */
    private UploadedPhoto lockForUpload(PhotoContentCommand command, ListingViewer viewer, Instant now) {
        requireWellFormed(command.listingId());
        requireWellFormed(command.photoId());
        LockedListing listing = lockForDrafting(command.listingId(), viewer, now);
        ListingPhoto photo = photos.findInListing(command.listingId(), command.photoId())
                .filter(found -> found.uploadedBy().equals(viewer.userId()))
                .orElseThrow(ListingNotFoundException::new);
        RevisionPhotoEntry membership = photos.findFirstMembership(command.listingId(), command.photoId())
                .filter(entry -> !entry.removed())
                .orElseThrow(ListingNotFoundException::new);
        requireDraft(listing, revision(listing, membership.revisionNo()));
        return new UploadedPhoto(listing, photo, membership);
    }

    private ListingRevision revision(LockedListing listing, int revisionNo) {
        return listings.findRevision(listing.row().listingId(), revisionNo).orElseThrow(ListingNotFoundException::new);
    }

    private static void requireDraft(LockedListing listing, ListingRevision revision) {
        requireNotArchived(listing.row(), listing.agreementEnded());
        // listing-publish US-2 AC-5: a revision's photos are locked from its submission on
        if (revision.status() != RevisionStatus.DRAFT) {
            throw new RevisionStateException(RevisionStateException.Reason.REVISION_NOT_DRAFT);
        }
    }

    /** listing-publish US-9 AC-3: an archived listing takes no command, its archive stored or effective. */
    private static void requireNotArchived(ListingRow row, boolean agreementEnded) {
        if (row.storedState().effective(agreementEnded) == ListingState.ARCHIVED) {
            throw ListingRefusedException.archived();
        }
    }

    /**
     * ADR-013 decision 2 (E06-S13 spec 3.7, 4.5): only what brings a new photo in asks; every other command goes on while
     * the intake is paused.
     */
    private void requireIntakeOpen(Instant now) {
        if (!gate.open(now)) {
            throw refused(Reason.MEDIA_INTAKE_PAUSED);
        }
    }

    /**
     * listing-publish US-3 AC-1, BR-5: the unit's current photo permission, read while E05's agreement row is held under
     * its share lock, so a permission taken back at the same time waits for this command or is seen by it. No answer is
     * no permission. When E05 says that the unit may not be advertised at all, that is the refusal (US-3 E-7): the photo
     * consent, which E05 then answers as off, is not what is missing.
     */
    private void requirePermission(ListingRow row, SpaceLabel label, Instant now) {
        Optional<AdvertisingAnswerFacts> answer = rights.answerUnderShareLock(row.unitId(), row.agreementId(), now);
        if (answer.isPresent() && !answer.get().allowed()) {
            throw refused(Reason.ADVERTISING_RIGHT_OFF);
        }
        Optional<AdvertisingReviewFacts> review =
                answer.flatMap(given -> rights.review(row.unitId(), row.agreementId(), now));
        if (!PhotoPermissionPolicy.mayUpload(review.map(AdvertisingReviewFacts::interiorPhotos).orElse(false))) {
            throw refused(Reason.PHOTO_PERMISSION_OFF);
        }
        if (!PhotoPermissionPolicy.mayUseLabel(label,
                review.map(AdvertisingReviewFacts::exteriorPhotos).orElse(false))) {
            throw refused(Reason.EXTERIOR_PERMISSION_OFF);
        }
    }

    /** ADR-013 decision 1, listing-publish BR-5: the answer names the group of the other photo, never the photo. */
    private void requireNoDuplicate(ListingRow row, String contentSha256) {
        duplicates.reasonAgainst(row.unitId(), contentSha256).ifPresent(reason -> {
            throw refused(reason);
        });
    }

    private void requireRecordLeft(String uploaderId, Instant now) {
        lockWaits.boundWait();
        photos.lockUploader(uploaderId);
        Instant since = now.minus(HOUR);
        if (photos.countCreatedSince(uploaderId, since) >= RECORDS_PER_HOUR) {
            Instant oldest = photos.oldestCreatedSince(uploaderId, since).orElse(now);
            throw new PhotoRateLimitedException("records", secondsUntil(oldest.plus(HOUR), now));
        }
    }

    private void requireBodyLeft(String uploaderId, Instant now) {
        lockWaits.boundWait();
        photos.lockUploader(uploaderId);
        if (photos.countLiveClaims(uploaderId, now) >= BODIES_PER_UPLOADER) {
            Instant end = photos.earliestClaimEnd(uploaderId, now).orElse(now);
            throw new PhotoRateLimitedException("bodies", secondsUntil(end, now));
        }
    }

    /** Whole seconds, rounded up, so a retry after them is not early. */
    private static long secondsUntil(Instant end, Instant now) {
        return Duration.between(now, end).plusSeconds(1).minusNanos(1).toSeconds();
    }

    private ListingHistoryEntry history(ListingHistoryAction action, int revisionNo, ListingViewer viewer,
                                        Instant at) {
        return new ListingHistoryEntry(ids.generateId(), action, revisionNo, viewer.userId(), at);
    }

    private ListingPhotoView viewOf(ListingPhoto photo, RevisionPhotoEntry entry, Instant now) {
        Map<String, String> names = staff.displayNames(List.of(photo.photographerId()));
        return ListingPhotoQueryService.viewOf(photo, entry, names.get(photo.photographerId()), now);
    }

    private static ListingPhotoRefusedException refused(Reason reason) {
        return new ListingPhotoRefusedException(reason);
    }

    /** A malformed id answers as an unknown one, before any read. */
    private static void requireWellFormed(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            throw new ListingNotFoundException();
        }
    }

    private static int requireNumber(Integer revisionNoOrNull) {
        if (revisionNoOrNull == null) {
            throw new ListingNotFoundException();
        }
        return revisionNoOrNull;
    }

    private static Instant now() {
        return AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
    }

    /** The listing's row as it stands behind its lock, and whether its agreement ended. */
    private record LockedListing(ListingRow row, boolean agreementEnded) {
    }

    /** The caller's photo with its membership of a Draft. */
    private record UploadedPhoto(LockedListing listing, ListingPhoto photo, RevisionPhotoEntry membership) {
    }
}
