package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.PhotographersView;
import vn.sunvibe.listing.core.application.query.RevisionPhotosView;

/** Use Case - the reads of a revision's photos (listing-publish US-3; E06-S11 spec 4.5, 4.6). */
public interface ListingPhotoQueryUseCase {

    /**
     * The revision's photos, for whoever may read the listing (listing BR-5).
     *
     * @throws ListingNotFoundException the listing or revision is unknown, malformed or out of the caller's scope
     */
    RevisionPhotosView revisionPhotos(String listingId, Integer revisionNoOrNull, ListingViewer viewer);

    /**
     * The staff a photo of the listing may name as its photographer, for the assigned Sale only.
     *
     * @throws ListingNotFoundException the listing is unknown or malformed, or the caller does not draft it
     */
    PhotographersView photographers(String listingId, ListingViewer viewer);
}
