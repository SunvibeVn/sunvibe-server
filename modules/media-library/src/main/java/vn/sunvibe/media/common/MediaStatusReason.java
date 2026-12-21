package vn.sunvibe.media.common;

/**
 * The content reasons the image processor may answer for a refused file (ADR-013 decision 2). A consumer maps them by
 * name to its own stored reasons; this type holds no lifecycle reason of any consumer. These are exactly the six content
 * reasons of the processor protocol: a seventh constant needs a change of that protocol, and it breaks the worker's
 * exhaustive mapping at compile time, on purpose.
 */
public enum MediaStatusReason {
    /** REJECTED: not a supported still image format (survey-media spec 4.5). */
    UNSUPPORTED_FORMAT,
    /** REJECTED: not readable, truncated or corrupt, or over the processor limits twice. */
    UNREADABLE,
    /** REJECTED: an animation or image sequence. */
    ANIMATED,
    /** REJECTED: a still with a video track or appended video (a motion photo). */
    MOTION_PHOTO,
    /** REJECTED: another payload inside or after the image. */
    COMPOSITE_FILE,
    /** REJECTED: more than 120,000,000 pixels or 16,384 px on a side (survey-media spec A-3). */
    TOO_MANY_PIXELS
}
