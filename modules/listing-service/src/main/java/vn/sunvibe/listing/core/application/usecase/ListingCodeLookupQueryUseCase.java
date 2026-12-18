package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.application.query.ListingCodeLookupView;

/**
 * Use Case - the code lookup (listing-detail US-12, E07-S15b spec section 4.3, E07S15b-D2 to D9): the one listing a
 * code or a public link names, with its state, its verdict now, its place and its current Sale, for a staff member who
 * may read it. One snapshot without a lock; no write and no log line.
 */
public interface ListingCodeLookupQueryUseCase {

    /**
     * The listing the text names, as the caller may read it. A text that is no listing code, a code no listing holds and
     * a listing outside the caller's scope give the same no-match view; an owner request code gives its own view.
     */
    ListingCodeLookupView lookup(String text, ListingViewer viewer);
}
