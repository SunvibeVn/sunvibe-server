package vn.sunvibe.listing.core.domain.policy.photo;

import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository.ReadyPhoto;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Which public copies a listing should have against those it has, and the limits of an attempt and of a removal
 * (listing-publish E06-S14 spec 3.4 to 3.6, 5.3; ADR-013 amendment, points 2 and 3). Each number of the table of spec 3.5
 * that the application uses is written here, and nowhere else.
 */
public final class PhotoCopyPolicy {

    /** One call of a store or of the image host, its whole answer included. */
    public static final Duration CALL = Duration.ofSeconds(10);
    /** How long the only claim of an attempt holds it: above the four calls it can make. */
    public static final Duration LEASE = Duration.ofMinutes(2);
    /** Attempts of one photo, the first one included. */
    public static final int MAX_ATTEMPTS = 6;
    /** Attempts one instance makes at a time. */
    public static final int PARALLEL_ATTEMPTS = 2;
    /** After the end of an attempt's lease: the write that ran last has its own deadline, and a minute is the margin. */
    public static final Duration SECOND_PASS_AFTER = CALL.plusMinutes(1);
    /** A pass that failed is made again after this, without a limit. */
    public static final Duration PASS_RETRY = Duration.ofMinutes(1);
    /** Copies of one removal delivery: their addresses are one purge. */
    public static final int COPIES_PER_REMOVAL = 15;
    /** All calls of one removal delivery together, below the time the outbox gives a delivery. */
    public static final Duration REMOVAL_TIME = Duration.ofSeconds(8);
    /** Without a finished sweep for this long, operations are told, and again after {@link #SWEEP_OVERDUE_REPEAT}. */
    public static final Duration SWEEP_OVERDUE_AFTER = Duration.ofHours(2);
    public static final Duration SWEEP_OVERDUE_REPEAT = Duration.ofHours(1);

    private static final List<Duration> WAITS = List.of(Duration.ofSeconds(30), Duration.ofMinutes(1),
            Duration.ofMinutes(2), Duration.ofMinutes(5), Duration.ofMinutes(10));

    private PhotoCopyPolicy() {
    }

    /** The attempt that follows a failed one. */
    public record Retry(String photoId, int attemptNo, Instant dueAt) {
    }

    /** An attempt to record. */
    public record NewAttempt(String photoId, int attemptNo, Instant dueAt) {
    }

    /** The copies that no longer have a reason to exist, and the attempts that are missing. */
    public record Difference(List<PhotoCopy> leaving, List<NewAttempt> starting) {

        public Difference {
            leaving = List.copyOf(leaving);
            starting = List.copyOf(starting);
        }

        /** Whether one of them was public, so that the consumer of the removal event has work. */
        public boolean removesLive() {
            return leaving.stream().anyMatch(PhotoCopy::wasLive);
        }

        public boolean isEmpty() {
            return leaving.isEmpty() && starting.isEmpty();
        }
    }

    /**
     * What has to change so that exactly the shown photos have a copy.
     *
     * @param shown           the photos the listing shows now, in their order; none when the listing itself is not shown
     * @param notGone         its copies that are not GONE; one on its way out already is left to it
     * @param imageIdsWithRow the live copies that have a row among the photos of the publication
     * @param failedPhotoIds  the photos that wait for an operator
     * @param retryOrNull     the attempt that follows one that has just failed
     */
    public static Difference difference(List<ReadyPhoto> shown, List<PhotoCopy> notGone, Set<String> imageIdsWithRow,
                                        Set<String> failedPhotoIds, Retry retryOrNull, Instant now) {
        Map<String, ReadyPhoto> shownById = new HashMap<>();
        shown.forEach(photo -> shownById.put(photo.photoId(), photo));
        Set<String> withCopy = new HashSet<>();
        List<PhotoCopy> leaving = new ArrayList<>();
        for (PhotoCopy copy : notGone) {
            if (copy.state() != PhotoCopyState.COPYING && copy.state() != PhotoCopyState.LIVE) {
                continue;
            }
            if (stays(copy, shownById.get(copy.photoId()), imageIdsWithRow)) {
                withCopy.add(copy.photoId());
            } else {
                leaving.add(copy);
            }
        }
        List<NewAttempt> starting = shown.stream()
                .filter(photo -> !photo.marked() && !withCopy.contains(photo.photoId())
                        && !failedPhotoIds.contains(photo.photoId()))
                .map(photo -> attempt(photo.photoId(), retryOrNull, now))
                .toList();
        return new Difference(leaving, starting);
    }

    /** When a failed attempt is followed by another one; empty when the photo is recorded as failed instead. */
    public static Optional<Retry> retryAfter(PhotoCopy failed, PhotoCopyErrorCode code, Instant now) {
        if (code.permanent() || failed.attemptNo() >= MAX_ATTEMPTS) {
            return Optional.empty();
        }
        return Optional.of(new Retry(failed.photoId(), failed.attemptNo() + 1,
                now.plus(WAITS.get(failed.attemptNo() - 1))));
    }

    public static Instant leaseEnd(Instant now) {
        return now.plus(LEASE);
    }

    /** Whether a write that begins now ends inside the lease. */
    public static boolean mayWrite(Instant leaseUntil, Instant now) {
        return !now.plus(CALL).isAfter(leaseUntil);
    }

    /** When no write of the attempt can land any more: its files are deleted once more, and its addresses asked. */
    public static Instant secondPassAt(PhotoCopy copy, Instant removingAt) {
        Instant from = copy.leaseUntilOrNull() == null ? removingAt : copy.leaseUntilOrNull();
        return from.plus(SECOND_PASS_AFTER);
    }

    /**
     * A mark lets no copy become public, so it ends an attempt; it takes nothing away that is public, so a live copy with
     * its row stays (spec 3.6).
     */
    private static boolean stays(PhotoCopy copy, ReadyPhoto shownOrNull, Set<String> imageIdsWithRow) {
        if (shownOrNull == null) {
            return false;
        }
        return copy.state() == PhotoCopyState.LIVE ? imageIdsWithRow.contains(copy.imageId()) : !shownOrNull.marked();
    }

    private static NewAttempt attempt(String photoId, Retry retryOrNull, Instant now) {
        return retryOrNull != null && retryOrNull.photoId().equals(photoId)
                ? new NewAttempt(photoId, retryOrNull.attemptNo(), retryOrNull.dueAt())
                : new NewAttempt(photoId, 1, now);
    }
}
