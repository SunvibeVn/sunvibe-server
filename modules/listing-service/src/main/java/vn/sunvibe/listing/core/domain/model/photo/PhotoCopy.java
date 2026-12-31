package vn.sunvibe.listing.core.domain.model.photo;

import vn.sunvibe.media.common.VariantKind;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One attempt to make a photo public, from its record to its removal (listing-publish E06-S14 spec 5.2; ADR-013 decision
 * 4). The rules are the CHECKs of {@code listing_photo_copies}. Its {@code imageId} is the random name of its two files in
 * the public store, drawn anew for each attempt. It is claimed once, so its lease never changes.
 */
public record PhotoCopy(String imageId, String photoId, String listingId, PhotoCopyState state, int attemptNo,
                        Instant dueAt, String leaseTokenOrNull, Instant leaseUntilOrNull, Instant liveAtOrNull,
                        Instant removingAtOrNull, Instant firstPassAtOrNull, int removalFailures) {

    private static final Pattern IMAGE_ID = Pattern.compile("[0-9a-f]{32}");
    private static final Pattern KEY = Pattern.compile("([0-9a-f]{32})/(?:1600|400)\\.jpg");

    public PhotoCopy {
        if (imageId == null || !IMAGE_ID.matcher(imageId).matches() || photoId == null || listingId == null
                || state == null || dueAt == null || attemptNo < 1 || removalFailures < 0) {
            throw new IllegalArgumentException("a copy has its random name, its photo, its state and its attempt");
        }
        if ((leaseTokenOrNull == null) != (leaseUntilOrNull == null)) {
            throw new IllegalArgumentException("a lease has its token and its end, or neither");
        }
        boolean leaving = state == PhotoCopyState.REMOVING || state == PhotoCopyState.GONE;
        if (leaving != (removingAtOrNull != null) || (state == PhotoCopyState.COPYING && liveAtOrNull != null)
                || (state == PhotoCopyState.LIVE && (liveAtOrNull == null || leaseTokenOrNull == null))
                || (firstPassAtOrNull != null && (!leaving || liveAtOrNull != null))) {
            throw new IllegalArgumentException("a copy's state has the times it needs and no other");
        }
    }

    /** Whether an answer has named it: then the consumer of the removal event takes it away, otherwise the worker. */
    public boolean wasLive() {
        return liveAtOrNull != null;
    }

    /** From its end on, nothing goes live under a lease. An attempt that nobody claimed has none. */
    public boolean leaseEnded(Instant now) {
        return leaseUntilOrNull != null && !now.isBefore(leaseUntilOrNull);
    }

    /** The key of one of its two files in the public store. The full size is never made public. */
    public static String keyOf(String imageId, VariantKind kind) {
        return switch (kind) {
            case PREVIEW -> imageId + "/1600.jpg";
            case THUMBNAIL -> imageId + "/400.jpg";
            case FULL -> throw new IllegalArgumentException("the full size of a photo has no public copy");
        };
    }

    public static List<String> keysOf(String imageId) {
        return List.of(keyOf(imageId, VariantKind.PREVIEW), keyOf(imageId, VariantKind.THUMBNAIL));
    }

    /** The copy a key belongs to: only when it is exactly one of the two keys of that name. */
    public static Optional<String> imageIdOf(String key) {
        Matcher matcher = KEY.matcher(key);
        return matcher.matches() ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    /** Neither its public name nor the token reaches a log through this text. */
    @Override
    public String toString() {
        return "PhotoCopy[photoId=" + photoId + ", state=" + state + "]";
    }
}
