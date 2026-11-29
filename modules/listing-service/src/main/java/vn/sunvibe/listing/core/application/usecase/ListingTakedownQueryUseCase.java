package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.EarlierListingsView;
import vn.sunvibe.listing.core.application.query.TakedownMarksView;

/**
 * Use Case - what earlier urgent unpublishes of a unit say about a listing (listing-publish BR-7, BR-12, US-1 AC-6, US-4
 * AC-2; E06-S9 spec E06S9-D10, D12). Each read is one snapshot without a lock.
 */
public interface ListingTakedownQueryUseCase {

    /**
     * The listing's open takedown marks: their count for every viewer who may read the listing, their details only for a
     * viewer who may read reviews.
     *
     * @throws ListingNotFoundException the listing is unknown or malformed, or outside the viewer's scope (listing BR-5)
     */
    TakedownMarksView marks(String listingId, ListingViewer viewer);

    /**
     * The earlier listings of the listing's unit and mode and the property's other units' listings that are urgently
     * unpublished or left an open mark.
     *
     * @throws org.springframework.security.access.AccessDeniedException the viewer may not read reviews, before any
     *                                                                    read (listing-publish BR-7)
     * @throws ListingNotFoundException                                   the listing is unknown or malformed
     */
    EarlierListingsView earlierListings(String listingId, ListingViewer viewer);
}
