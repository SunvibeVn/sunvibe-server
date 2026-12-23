package vn.sunvibe.listing.core.domain.model.photo;

/**
 * How far a listing photo has come (listing-publish E06-S11 spec 5.1, E06-S12 spec 3.2). READY, REJECTED and FAILED are
 * final: a finished photo never changes its status again.
 */
public enum PhotoStatus {
    /** Recorded, its bytes still to come. */
    AWAITING_CONTENT,
    /** Its bytes are in the listing quarantine: being checked, or waiting for it, and shown to nobody. */
    RECEIVED,
    /** Scanned and processed: its three private copies are stored. */
    READY,
    /** The file itself is the problem; {@link PhotoRejectionReason} says which. */
    REJECTED,
    /** It could not be processed, through no fault of the file: the photo is removed and added again. */
    FAILED
}
