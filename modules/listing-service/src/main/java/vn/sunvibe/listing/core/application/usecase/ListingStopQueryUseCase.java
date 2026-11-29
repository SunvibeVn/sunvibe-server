package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.ListingArchiveView;
import vn.sunvibe.listing.core.application.query.ListingStopsView;

/**
 * Use Case - the controls read of a listing's stops and its archive read (listing-publish US-8, US-9; E06-S8 spec
 * E06S8-D10; E06-S9 spec E06S9-D12).
 */
public interface ListingStopQueryUseCase {

    /**
     * What stops the listing and what the viewer may do about it, in one snapshot.
     *
     * @throws ListingNotFoundException the listing is unknown or malformed, or outside the viewer's scope (listing BR-5)
     */
    ListingStopsView stops(String listingId, ListingViewer viewer);

    /**
     * Whether and why the listing is archived, in one snapshot (listing-publish US-9 AC-2, AC-3; E06-S9 spec E06S9-D12).
     *
     * @throws ListingNotFoundException the listing is unknown or malformed, or outside the viewer's scope (listing BR-5)
     */
    ListingArchiveView archive(String listingId, ListingViewer viewer);
}
