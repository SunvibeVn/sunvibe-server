package vn.sunvibe.listing.core.application.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.ListingConditions;
import vn.sunvibe.listing.core.domain.model.listing.ListingPublication;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode;
import vn.sunvibe.listing.core.domain.model.photo.PhotoDisplayScope;
import vn.sunvibe.listing.core.domain.policy.listing.ListingDisplayPolicy;
import vn.sunvibe.listing.core.domain.policy.photo.PhotoCopyPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository.ReadyPhoto;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.shared.outbox.EventOutboxPort;
import vn.sunvibe.shared.outbox.ListingChangedEvent;
import vn.sunvibe.shared.outbox.ListingPhotoRemovalEvent;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The steps of the public photo copies that more than one caller runs, each inside its caller's transaction
 * (listing-publish E06-S14 spec 5.3, 5.4; ADR-013 decision 4). Lock order: the listing's row, then E05's agreement, then
 * the copies.
 */
@Component
public class PhotoCopySteps {

    /** ADR-013 decision 4: at least 128 random bits for each attempt. */
    private static final int IMAGE_ID_BYTES = 16;

    /** What became of an attempt whose two files are written. */
    public enum StepOutcome {
        LIVE,
        /** Its photo may not become public now: the attempt is being removed. */
        ABANDONED,
        /** It was moved to removal meanwhile, or its lease has ended: whoever moves it removes it. */
        LOST
    }

    private final ListingDomainRepository listings;
    private final ListingPhotoDomainRepository photos;
    private final ListingPhotoCopyDomainRepository copies;
    private final DisplayConditionsAssembler conditions;
    private final AdvertisingRightPort rights;
    private final PhotoPublicationSettings settings;
    private final EventOutboxPort outbox;
    private final Supplier<String> imageIds;

    @Autowired
    public PhotoCopySteps(ListingDomainRepository listings, ListingPhotoDomainRepository photos,
                          ListingPhotoCopyDomainRepository copies, DisplayConditionsAssembler conditions,
                          AdvertisingRightPort rights, PhotoPublicationSettings settings, EventOutboxPort outbox) {
        this(listings, photos, copies, conditions, rights, settings, outbox, randomImageIds());
    }

    /** The names are a seam of the tests; production draws them at random. */
    PhotoCopySteps(ListingDomainRepository listings, ListingPhotoDomainRepository photos,
                   ListingPhotoCopyDomainRepository copies, DisplayConditionsAssembler conditions,
                   AdvertisingRightPort rights, PhotoPublicationSettings settings, EventOutboxPort outbox,
                   Supplier<String> imageIds) {
        this.listings = listings;
        this.photos = photos;
        this.copies = copies;
        this.conditions = conditions;
        this.rights = rights;
        this.settings = settings;
        this.outbox = outbox;
        this.imageIds = imageIds;
    }

    /**
     * Brings the listing's copies to what it shows now, behind its row lock: a copy whose photo is not shown is on its way
     * out, a shown photo without one gets an attempt, and copies that were public are announced to their consumer. A second
     * run changes nothing. E05 is read without a lock: a withdrawal after the read has an event of its own, and only the
     * step to live makes something public.
     *
     * @param retryOrNull the attempt that follows one that has just failed
     */
    public void converge(String listingId, Instant now, PhotoCopyPolicy.Retry retryOrNull) {
        if (listings.lockRow(listingId).isPresent()) {
            convergeLocked(listingId, now, retryOrNull);
        }
    }

    /**
     * Makes the attempt public, or abandons it when its photo may not become public any more, marked ones included (spec
     * 5.4). It runs at READ COMMITTED: behind the listing's row lock E05 is read under its share lock, so a withdrawal is
     * seen or waits. The facts are judged as of the row lock, the lease as of E05's lock, because both waits take time.
     */
    public StepOutcome goLive(PhotoCopy attempt, InstantSource clock) {
        String listingId = attempt.listingId();
        listings.lockRow(listingId);
        Instant judgedAt = nowOf(clock);
        Optional<Integer> liveRevisionNo = settings.publicationEnabled() ? copies.findApprovedLiveRevisionNo(listingId)
                : Optional.empty();
        if (liveRevisionNo.isEmpty() || !mayBecomePublic(attempt, liveRevisionNo.get(), judgedAt)) {
            return copies.beginRemoval(attempt, judgedAt, null) ? StepOutcome.ABANDONED : StepOutcome.LOST;
        }
        if (!copies.putLive(attempt.imageId(), attempt.leaseTokenOrNull(), nowOf(clock))) {
            return StepOutcome.LOST;
        }
        if (copies.linkImages(listingId, liveRevisionNo.get(), List.of(attempt.imageId())) != 1) {
            throw new IllegalStateException("A photo that may become public got no image row.");
        }
        outbox.append(ListingChangedEvent.now(listingId));
        return StepOutcome.LIVE;
    }

    /**
     * Ends a failed attempt (spec 3.4): its next one is recorded with its wait while the photo is still shown, or after the
     * last one the photo as failed. An attempt that moved meanwhile, to live included, is left alone.
     *
     * @return whether the photo is now recorded as failed and waits for an operator
     */
    public boolean fail(PhotoCopy attempt, PhotoCopyErrorCode code, Instant now) {
        listings.lockRow(attempt.listingId());
        if (!copies.beginRemoval(attempt, now, code)) {
            return false;
        }
        Optional<PhotoCopyPolicy.Retry> retry = PhotoCopyPolicy.retryAfter(attempt, code, now);
        if (retry.isEmpty()) {
            copies.recordFailure(attempt.photoId(), attempt.listingId(), code, attempt.attemptNo(), now);
            return true;
        }
        convergeLocked(attempt.listingId(), now, retry.get());
        return false;
    }

    private void convergeLocked(String listingId, Instant now, PhotoCopyPolicy.Retry retryOrNull) {
        PhotoCopyPolicy.Difference difference = PhotoCopyPolicy.difference(shownPhotos(listingId, now),
                copies.findNotGone(listingId), copies.findImageIdsWithRow(listingId), copies.findFailedPhotoIds(listingId),
                retryOrNull, now);
        // An image row exists only for a live copy, so it goes before its copy leaves that state
        copies.deleteImageRows(difference.leaving().stream().filter(PhotoCopy::wasLive).map(PhotoCopy::imageId).toList());
        for (PhotoCopy copy : difference.leaving()) {
            if (!copies.beginRemoval(copy, now, null)) {
                throw new IllegalStateException("A copy moved behind the listing's row lock.");
            }
        }
        for (PhotoCopyPolicy.NewAttempt attempt : difference.starting()) {
            copies.insertAttempt(imageIds.get(), attempt.photoId(), listingId, attempt.attemptNo(), attempt.dueAt(), now);
        }
        if (difference.removesLive()) {
            outbox.append(ListingPhotoRemovalEvent.now(listingId));
        }
    }

    /**
     * The photos the public may see now, marked ones too (spec 3.1, conditions 1 to 4). With publication off none is shown,
     * and neither the listing's conditions nor its photos are read.
     */
    private List<ReadyPhoto> shownPhotos(String listingId, Instant now) {
        if (!settings.publicationEnabled()) {
            return List.of();
        }
        Optional<Integer> liveRevisionNo = copies.findApprovedLiveRevisionNo(listingId);
        if (liveRevisionNo.isEmpty()) {
            return List.of();
        }
        PhotoDisplayScope scope = shownScope(listingId, now);
        return scope.coversNothing() ? List.of() : photos.findReadyPhotos(listingId, liveRevisionNo.get()).stream()
                .filter(photo -> scope.covers(photo.label())).toList();
    }

    /** The labels the public may see of the listing; none when it is not shown or its facts cannot be read. */
    private PhotoDisplayScope shownScope(String listingId, Instant now) {
        ListingRow row = listings.findRow(listingId).orElseThrow();
        Optional<ListingPublication> publication = listings.findPublication(row.code().value());
        if (publication.isEmpty()) {
            return PhotoDisplayScope.NONE;
        }
        FreshnessSummary freshness = listings.findFreshnessSummary(listingId);
        ListingConditions entry = conditions.withoutLock(List.of(row), Map.of(listingId, freshness), now).getFirst();
        boolean shown = entry.readable() && ListingDisplayPolicy.liveReasons(entry.conditionsOrNull(),
                publication.get().terms(), now).isEmpty();
        return shown ? entry.photos() : PhotoDisplayScope.NONE;
    }

    /** Spec 3.1, conditions 2 to 4, and 3.6: the listing is shown, and the photo in its live revision is not marked. */
    private boolean mayBecomePublic(PhotoCopy attempt, int liveRevisionNo, Instant now) {
        ListingRow row = listings.findRow(attempt.listingId()).orElseThrow();
        Optional<ListingPublication> publication = listings.findPublication(row.code().value());
        if (publication.isEmpty() || !ListingDisplayPolicy.liveReasons(
                conditions.underShareLock(row, row.storedState(), now), publication.get().terms(), now).isEmpty()) {
            return false;
        }
        PhotoDisplayScope scope = rights.review(row.unitId(), row.agreementId(), now)
                .map(review -> new PhotoDisplayScope(review.interiorPhotos(), review.exteriorPhotos()))
                .orElse(PhotoDisplayScope.NONE);
        return photos.findReadyPhotos(attempt.listingId(), liveRevisionNo).stream()
                .anyMatch(photo -> photo.photoId().equals(attempt.photoId()) && !photo.marked()
                        && scope.covers(photo.label()));
    }

    private static Instant nowOf(InstantSource clock) {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static Supplier<String> randomImageIds() {
        SecureRandom random = new SecureRandom();
        return () -> {
            byte[] bytes = new byte[IMAGE_ID_BYTES];
            random.nextBytes(bytes);
            return HexFormat.of().formatHex(bytes);
        };
    }
}
