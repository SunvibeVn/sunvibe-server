package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.ListingStopsView;

/** Use Case - the controls read of a listing's stops (listing-publish US-8; E06-S8 spec E06S8-D10). */
public interface ListingStopQueryUseCase {

    /**
     * What stops the listing and what the viewer may do about it, in one snapshot.
     *
     * @throws ListingNotFoundException the listing is unknown or malformed, or outside the viewer's scope (listing BR-5)
     */
    ListingStopsView stops(String listingId, ListingViewer viewer);
}
