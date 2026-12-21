package vn.sunvibe.listing.core.domain.model.photo;

import vn.sunvibe.media.common.MediaStatusReason;

/**
 * Why a listing photo was REJECTED (listing-publish E06-S12 spec 4.1): stored, and shown to whoever may read the photo.
 * The first six are the image processor's reasons, the last two the scanner's.
 */
public enum PhotoRejectionReason {
    /** Not a supported still image format. */
    UNSUPPORTED_FORMAT,
    /** Not readable, truncated or corrupt, or over the processor's limits twice. */
    UNREADABLE,
    /** An animation or image sequence. */
    ANIMATED,
    /** A still with a video track or appended video. */
    MOTION_PHOTO,
    /** Another payload inside or after the image. */
    COMPOSITE_FILE,
    /** More pixels, or a longer side, than the processor takes. */
    TOO_MANY_PIXELS,
    /** The scanner found malware. */
    MALWARE_DETECTED,
    /** The scanner could not check the whole file within its limits, three times. */
    SCAN_LIMIT_EXCEEDED;

    /** Exhaustive on purpose: a seventh reason of the processor breaks the build here until it is given one. */
    public static PhotoRejectionReason of(MediaStatusReason reason) {
        return switch (reason) {
            case UNSUPPORTED_FORMAT -> UNSUPPORTED_FORMAT;
            case UNREADABLE -> UNREADABLE;
            case ANIMATED -> ANIMATED;
            case MOTION_PHOTO -> MOTION_PHOTO;
            case COMPOSITE_FILE -> COMPOSITE_FILE;
            case TOO_MANY_PIXELS -> TOO_MANY_PIXELS;
        };
    }
}
