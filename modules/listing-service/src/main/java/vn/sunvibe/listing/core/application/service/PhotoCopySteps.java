package vn.sunvibe.listing.core.application.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.ListingConditions;
import vn.sunvibe.listing.core.domain.model.listing.ListingPublication;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.listing.core.domain.model.photo.PhotoDisplayScope;
import vn.sunvibe.listing.core.domain.policy.listing.ListingDisplayPolicy;
import vn.sunvibe.listing.core.domain.policy.photo.PhotoCopyPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository.ReadyPhoto;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.shared.outbox.EventOutboxPort;
import vn.sunvibe.shared.outbox.ListingPhotoRemovalEvent;

import java.security.SecureRandom;
import java.time.Instant;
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

    private final ListingDomainRepository listings;
    private final ListingPhotoDomainRepository photos;
    private final ListingPhotoCopyDomainRepository copies;
    private final DisplayConditionsAssembler conditions;
    private final PhotoPublicationSettings settings;
    private final EventOutboxPort outbox;
    private final Supplier<String> imageIds;

    @Autowired
    public PhotoCopySteps(ListingDomainRepository listings, ListingPhotoDomainRepository photos,
                          ListingPhotoCopyDomainRepository copies, DisplayConditionsAssembler conditions,
                          PhotoPublicationSettings settings, EventOutboxPort outbox) {
        this(listings, photos, copies, conditions, settings, outbox, randomImageIds());
    }

    /** The names are a seam of the tests; production draws them at random. */
    PhotoCopySteps(ListingDomainRepository listings, ListingPhotoDomainRepository photos,
                   ListingPhotoCopyDomainRepository copies, DisplayConditionsAssembler conditions,
                   PhotoPublicationSettings settings, EventOutboxPort outbox, Supplier<String> imageIds) {
        this.listings = listings;
        this.photos = photos;
        this.copies = copies;
        this.conditions = conditions;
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
        if (listings.lockRow(listingId).isEmpty()) {
            return;
        }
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

    private static Supplier<String> randomImageIds() {
        SecureRandom random = new SecureRandom();
        return () -> {
            byte[] bytes = new byte[IMAGE_ID_BYTES];
            random.nextBytes(bytes);
            return HexFormat.of().formatHex(bytes);
        };
    }
}
