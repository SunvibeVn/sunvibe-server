package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.ListingPublicListView;
import vn.sunvibe.listing.core.application.query.ListingPublicView;

/**
 * Use Case - the anonymous answer about one listing (listing-publish E06-S7 spec E06S7-D5; US-5 AC-5, US-7 AC-7;
 * ADR-012 decisions 1, 2, 4): the public data of its live revision, its URL words and the catalog's names of its
 * province and ward (listing-detail E07-S1 spec E07S1-D2), the date of its latest valid confirmation and the photos shown
 * now (listing-publish E06-S14 spec 5.6), only while every display condition holds at this read. The caller is anonymous:
 * no viewer, no scope.
 */
public interface ListingPublicQueryUseCase {

    /**
     * The public answer for the listing of that code, evaluated now.
     *
     * @throws ListingNotFoundException no publication row holds the code, its listing is not stored Published, or a
     *                                  display condition does not hold: one answer for all
     * @throws IllegalStateException    an E05 group, availability code or terms code listing does not know, a ward the
     *                                  catalog does not hold, or holds in another province, or any failure of a read:
     *                                  never caught, so the answer fails closed
     */
    ListingPublicView publicListing(String code);

    /**
     * One page of the public list of shown listings, evaluated now (listing-search E07-S13 spec E07S13-D7 to D10; E07-S8
     * spec 5.2, E07S8-D8): 20 cards a page, only the listings published in the query's province and in one of its wards
     * when either is set, in the query's order (the latest confirmation first, or the monthly rent ascending or
     * descending, then as the latest confirmation), the count of those shown listings up to 1,000 and whether a next
     * page exists.
     *
     * @param query the page, 1 to 50, the province or null, up to ten wards, and the order; the edge refuses any other
     *              value before this call
     * @throws IllegalArgumentException a page outside 1 to 50
     * @throws IllegalStateException    an entry listing cannot read, a publication of the page that cannot be read
     *                                  again, a ward the catalog does not hold, or holds in another province, or any
     *                                  failure of a read: never caught, so the whole answer fails closed
     */
    ListingPublicListView publicListings(ListingPublicListQuery query);
}
