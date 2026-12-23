package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.application.exception.ListingCursorException;
import vn.sunvibe.listing.core.application.query.ListingListView;

/**
 * Use Case - the internal listing list (listing-publish US-10 AC-1, AC-2, AC-5; E06-S16a spec E06S16a-D1 to D5): the
 * listings in the caller's scope, newest first, each with the verdict of its display conditions now, filtered. One
 * snapshot without a lock.
 */
public interface ListingListQueryUseCase {

    /**
     * At most 50 rows of the caller's scope that match every filter set, below the cursor when one is given.
     *
     * @throws ListingCursorException a caller who does not read every listing sent a cursor naming no listing they may
     *                                read now, before any candidate is read
     */
    ListingListView listings(ListingListQuery query, ListingViewer viewer);
}
