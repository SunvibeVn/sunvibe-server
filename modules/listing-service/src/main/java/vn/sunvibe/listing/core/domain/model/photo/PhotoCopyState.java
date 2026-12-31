package vn.sunvibe.listing.core.domain.model.photo;

/** Where one attempt to make a photo public stands (listing-publish E06-S14 spec 5.2). */
public enum PhotoCopyState {
    /** Recorded, waiting for the worker or being copied by it; no answer names its address. */
    COPYING,
    /** Public: the only state that has a row among the photos of a publication. */
    LIVE,
    /** Its files are being deleted and its addresses purged. */
    REMOVING,
    /** Both addresses answered 404. The row stays as the record of it. */
    GONE
}
