package vn.sunvibe.listing.core.domain.model.photo;

/** How far a listing photo's upload has come (listing-publish E06-S11 spec 5.1). */
public enum PhotoStatus {
    /** Recorded, its bytes still to come. */
    AWAITING_CONTENT,
    /** Its bytes are in the listing quarantine: not scanned, not processed, shown to nobody. */
    RECEIVED
}
