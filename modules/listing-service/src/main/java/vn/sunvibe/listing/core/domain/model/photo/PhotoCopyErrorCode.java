package vn.sunvibe.listing.core.domain.model.photo;

/**
 * Why an attempt to make a photo public, or the removal of its copy, did not succeed (listing-publish E06-S14 spec 5.4):
 * stored with the copy and logged with the photo's id. No answer holds one.
 */
public enum PhotoCopyErrorCode {
    /** The private store does not hold one of the photo's two processed files. */
    SOURCE_MISSING,
    /** A processed file is not the one its row describes. */
    SOURCE_DIFFERS,
    /** The private store did not answer in time. */
    SOURCE_UNAVAILABLE,
    /** The public store did not answer in time, for a write or for a removal. */
    PUBLIC_STORE_UNAVAILABLE,
    /** The public store holds an object of that name already. */
    PUBLIC_KEY_TAKEN,
    /** The attempt's lease ended before it was finished. */
    LEASE_ENDED,
    /** Another command held the listing for too long. */
    LISTING_BUSY,
    /** Any other error. */
    UNEXPECTED,
    /** The image host did not take the request to forget an address. */
    PURGE_FAILED,
    /** A removed address still answers. */
    STILL_PUBLIC;

    /** Whether another attempt would find the same: the photo is recorded as failed at once. */
    public boolean permanent() {
        return this == SOURCE_MISSING || this == SOURCE_DIFFERS;
    }
}
