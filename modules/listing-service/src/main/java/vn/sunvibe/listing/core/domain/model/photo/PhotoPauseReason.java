package vn.sunvibe.listing.core.domain.model.photo;

/**
 * Why listing takes no photos now (ADR-013 decision 2; listing-publish E06-S13 spec 3.7), stored with the pause as its
 * name. It is for the operator, in the row and in the log; the staff are told only that the intake is paused.
 */
public enum PhotoPauseReason {
    /** No clean sweep has ended since the row was made. */
    NOT_STARTED,
    /** The store answered its probe wrongly, or twice in a row not at all. */
    STORE,
    /** The same of the scanner. */
    SCANNER,
    /** The same of the image processor. */
    PROCESSOR,
    /** A photo waits for its check and nothing has worked on one for 10 minutes. */
    WORKER_STALE,
    /** The check of the photos is switched off, so a photo taken now would only wait. */
    PROCESSING_OFF,
    /** An object that should be gone could not be deleted in time. */
    DELETION_OVERDUE
}
