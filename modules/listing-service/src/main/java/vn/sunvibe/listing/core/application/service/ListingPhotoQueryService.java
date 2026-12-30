package vn.sunvibe.listing.core.application.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.ListingPhotoView;
import vn.sunvibe.listing.core.application.query.PhotographersView;
import vn.sunvibe.listing.core.application.query.RevisionPhotosView;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings;
import vn.sunvibe.listing.core.application.shared.PhotoIntakeGate;
import vn.sunvibe.listing.core.application.shared.external.account.PhotographerDirectoryPort;
import vn.sunvibe.listing.core.application.shared.external.account.StaffDirectoryPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoQueryUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.policy.listing.ListingAccessPolicy;
import vn.sunvibe.listing.core.domain.policy.photo.ListingPhotoRules;
import vn.sunvibe.listing.core.domain.policy.photo.PhotoPermissionPolicy;
import vn.sunvibe.listing.core.domain.policy.photo.RevisionPhotoPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.shared.time.AppClock;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Use Case Implementation - the reads of a revision's photos (listing-publish US-3; E06-S11 spec 4.5, 4.6). They write
 * nothing and take no lock; one snapshot serves each answer. The scope is checked before a photo or a name is read; out
 * of scope answers the same as unknown (listing BR-5).
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
@RequiredArgsConstructor
public class ListingPhotoQueryService implements ListingPhotoQueryUseCase {

    private static final Pattern ID = Pattern.compile("^[0-9A-Z]{26}$");

    private final ListingDomainRepository listings;
    private final ListingPhotoDomainRepository photos;
    private final AdvertisingRightPort rights;
    private final PhotographerDirectoryPort photographers;
    private final StaffDirectoryPort staff;
    private final ListingPhotoSettings settings;
    private final PhotoIntakeGate gate;

    @Override
    public RevisionPhotosView revisionPhotos(String listingId, Integer revisionNoOrNull, ListingViewer viewer) {
        Instant now = now();
        requireWellFormed(listingId);
        if (revisionNoOrNull == null) {
            throw new ListingNotFoundException();
        }
        ListingRow row = listings.findRow(listingId).orElseThrow(ListingNotFoundException::new);
        String assignee = assigneeOf(row.agreementId(), now);
        // listing BR-5, BR-16: reviewers and managers read every listing, a SALE only while the current assignee
        if (!ListingAccessPolicy.mayReadListing(viewer.expandedAuthorities(), viewer.userId(), assignee)) {
            throw new ListingNotFoundException();
        }
        ListingRevision revision = listings.findRevision(listingId, revisionNoOrNull)
                .orElseThrow(ListingNotFoundException::new);
        boolean draft = revision.status() == RevisionStatus.DRAFT;
        List<ListingPhotoDomainRepository.Member> shown = photos.findMembers(listingId, revision.revisionNo()).stream()
                .filter(member -> RevisionPhotoPolicy.belongs(revision.status(), member.photo(), now))
                .toList();
        Map<String, String> names = staff.displayNames(
                shown.stream().map(member -> member.photo().photographerId()).distinct().toList());
        Optional<AdvertisingReviewFacts> review = rights.review(row.unitId(), row.agreementId(), now);
        boolean interior = review.map(AdvertisingReviewFacts::interiorPhotos).orElse(false);
        // E06-S13 spec 4.3: with uploads off nobody waits for a pause to end
        boolean intakePaused = settings.uploadEnabled() && !gate.open(now);
        boolean mayUpload = draft && settings.uploadEnabled() && !intakePaused
                && PhotoPermissionPolicy.mayUpload(interior)
                && shown.size() < ListingPhotoRules.MAX_PHOTOS
                && ListingAccessPolicy.mayDraft(viewer.expandedAuthorities(), viewer.userId(), assignee);
        return new RevisionPhotosView(revision.revisionNo(),
                shown.stream()
                        .map(member -> viewOf(member.photo(), member.entry(),
                                names.get(member.photo().photographerId()), now))
                        .toList(),
                interior, review.map(AdvertisingReviewFacts::exteriorPhotos).orElse(false),
                review.map(AdvertisingReviewFacts::allowed).orElse(false), ListingPhotoRules.MAX_PHOTOS, mayUpload,
                intakePaused, settings.servingEnabled());
    }

    @Override
    public PhotographersView photographers(String listingId, ListingViewer viewer) {
        Instant now = now();
        requireWellFormed(listingId);
        ListingRow row = listings.findRow(listingId).orElseThrow(ListingNotFoundException::new);
        // listing BR-16: the names are for the Sale who fills the form, nobody else (E06-S11 spec 4.6)
        if (!ListingAccessPolicy.mayDraft(viewer.expandedAuthorities(), viewer.userId(),
                assigneeOf(row.agreementId(), now))) {
            throw new ListingNotFoundException();
        }
        return new PhotographersView(photographers.activeStaff().stream()
                .map(account -> new PhotographersView.Item(account.userId(), account.displayName()))
                .toList());
    }

    /**
     * A photo as every photo answer shows it at that time: its deadline only while its bytes are still to come, whether
     * its processing is late as of now (E06-S12 spec 3.3) and whether it is the cover (E06-S13 spec 4.3).
     */
    static ListingPhotoView viewOf(ListingPhoto photo, RevisionPhotoEntry entry, String photographerNameOrNull,
                                   Instant now) {
        return new ListingPhotoView(photo.id(), photo.status(), photo.spaceLabel(), photo.captionOrNull(),
                photo.capturedOn(), photo.photographerId(), photographerNameOrNull, entry.addedAt(),
                photo.status() == PhotoStatus.AWAITING_CONTENT ? photo.uploadDeadline() : null, photo.sizeBytes(),
                photo.rejectionReasonOrNull(), photo.isProcessingDelayed(now), entry.cover());
    }

    /** The current assignee of the agreement's basis lead; null when unassigned or E05 no longer returns a standing. */
    private String assigneeOf(String agreementId, Instant now) {
        return rights.standings(List.of(agreementId), now).stream()
                .filter(standing -> agreementId.equals(standing.agreementId()))
                .findFirst()
                .map(AgreementStandingFacts::basisLeadAssigneeIdOrNull)
                .orElse(null);
    }

    private static Instant now() {
        return AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
    }

    /** A malformed id answers as an unknown one, before any read. */
    private static void requireWellFormed(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            throw new ListingNotFoundException();
        }
    }
}
