package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.ListingHistoryView;

/**
 * Use Case - a listing's history (listing-publish US-10 AC-1; E06-S16a spec E06S16a-D6 to D9): its events, newest first,
 * with who acted and when, for a viewer who may read the listing. One snapshot without a lock.
 */
public interface ListingHistoryQueryUseCase {

    /**
     * At most 50 rows after the cursor's row; a cursor that is not a row of this listing answers an empty page.
     *
     * @throws ListingNotFoundException the listing is malformed, unknown or outside the viewer's scope (listing BR-5)
     */
    ListingHistoryView history(String listingId, String cursorOrNull, ListingViewer viewer);
}
