package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.application.query.ListingSitemapView;

/**
 * Use Case - the shown listings for the web app's sitemap (listing-detail E07-S4 spec E07S4-D8, 4.1; ADR-012 decision
 * 4). The caller is anonymous: no viewer, no scope.
 */
public interface ListingSitemapQueryUseCase {

    /**
     * The first 250 shown listings after that code in code order, evaluated now, or from the first one for null, and the
     * code to ask on with when at least one more follows them. The code may be that of a shown, a hidden or no listing.
     * Hidden listings change nothing in the answer: a caller learns neither that they exist nor their codes (listing
     * BR-4).
     *
     * @throws IllegalStateException a candidate whose facts listing cannot read, the ward of an entry the catalog does
     *                               not hold, or holds in another province, or any failure of a read: never caught, so
     *                               the whole answer fails closed and no shown listing is silently left out
     */
    ListingSitemapView sitemapEntries(String afterOrNull);
}
