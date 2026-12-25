package vn.sunvibe.listing.core.application.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.domain.policy.photo.PhotoProcessingPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository.StoredVariant;
import vn.sunvibe.shared.time.AppClock;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The safety stop of the sweep's media step (SV-396). Behind an empty or wrongly restored database a good copy looks like
 * one that nothing names, and the store keeps no versions (ADR-011 decision 1), so such a delete is final. "No row" is
 * therefore not enough: a copy is a left-over only when the row of its photo says so, because the photo's checking has
 * ended and other copies, or none, are recorded as its own. No application path deletes a photo's row or takes a photo out
 * of such a state, so an older backup of the database says it too. Every other copy that nothing names is held. The one
 * state that a restore can bring about is a failure: a photo that was being checked at the hour of the backup fails after
 * it, because its source is gone. The copies of a failed photo therefore wait, neither held nor left over.
 *
 * <p>Sources are not judged. ADR-011 decision 5 wants each gone within the hour, and one of 55 minutes is used by nobody
 * any more, whatever the database says.
 */
@Component
public class ListingPhotoOrphanGuard {

    private static final Logger log = LoggerFactory.getLogger(ListingPhotoOrphanGuard.class);

    static final String OFF_UNTIL = "app.listing.media.delete-orphans-until";
    /** The setting is for one look at one incident; left behind, it must not wait for the next one. */
    private static final Duration LONGEST_OFF = Duration.ofHours(24);

    private final ListingPhotoDomainRepository photos;
    private final Instant offUntilOrNull;

    /** @param offUntil the time (ISO 8601, with its zone) until which the stop is off; blank for none */
    @Autowired
    public ListingPhotoOrphanGuard(ListingPhotoDomainRepository photos,
                                   @Value("${" + OFF_UNTIL + ":}") String offUntil) {
        this(photos, offUntil, AppClock.currentUTC());
    }

    ListingPhotoOrphanGuard(ListingPhotoDomainRepository photos, String offUntil, Instant startedAt) {
        this.photos = photos;
        this.offUntilOrNull = offUntil.isBlank() ? null : Instant.parse(offUntil.strip());
        if (offUntilOrNull != null && offUntilOrNull.isAfter(startedAt.plus(LONGEST_OFF))) {
            throw new IllegalStateException(OFF_UNTIL + " may be at most " + LONGEST_OFF.toHours() + " hours ahead");
        }
        if (offUntilOrNull != null && offUntilOrNull.isAfter(startedAt)) {
            log.warn("{}: the safety stop of the listing photos' sweep is off until {}", OFF_UNTIL, offUntilOrNull);
        }
    }

    /** Copies that no row names: those that may go, and those that nobody can tell from good ones. One that waits is neither. */
    record Unnamed(Set<StoredVariant> leftOvers, Set<StoredVariant> held) {
    }

    /** An answer that the database does not give is the caller's failure, never a "no". */
    Unnamed unnamed(Collection<StoredVariant> copies, Instant now) {
        List<String> photoIds = copies.stream().map(StoredVariant::photoId).distinct().toList();
        // In this order: a photo that ends between the two reads is not settled yet, and one that had ended is known whole
        Set<String> settled = photos.findSettledPhotoIds(photoIds);
        Set<StoredVariant> recorded = photos.findVariantKeysOf(photoIds);
        Unnamed unnamed = new Unnamed(new HashSet<>(), new HashSet<>());
        for (StoredVariant copy : copies) {
            if (!recorded.contains(copy)) {
                (settled.contains(copy.photoId()) ? unnamed.leftOvers() : unnamed.held()).add(copy);
            }
        }
        if (!unnamed.leftOvers().isEmpty()) {
            Set<String> justFailed = photos.findFailedAfter(
                    unnamed.leftOvers().stream().map(StoredVariant::photoId).distinct().toList(),
                    now.minus(PhotoProcessingPolicy.FAILED_COPIES_KEPT));
            unnamed.leftOvers().removeIf(copy -> justFailed.contains(copy.photoId()));
        }
        if (offUntilOrNull != null && now.isBefore(offUntilOrNull) && !unnamed.held().isEmpty()) {
            log.warn("The safety stop of the listing photos' sweep is off: {} copies whose photo the database does not know"
                    + " as checked may be deleted", unnamed.held().size());
            unnamed.leftOvers().addAll(unnamed.held());
            unnamed.held().clear();
        }
        return unnamed;
    }
}
