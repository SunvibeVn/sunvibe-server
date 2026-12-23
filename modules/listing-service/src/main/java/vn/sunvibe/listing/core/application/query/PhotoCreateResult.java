package vn.sunvibe.listing.core.application.query;

/**
 * The photo a create recorded (listing-publish E06-S11 spec 4.2).
 *
 * @param replayed the same request was made before: this is the photo it recorded, and nothing was written now
 */
public record PhotoCreateResult(ListingPhotoView photo, boolean replayed) {
}
