package vn.sunvibe.listing.core.domain.model.listing;

/**
 * The orders of the public list (listing-search E07-S8 spec 4.1, E07S8-D7). listing-search BR-4 names three: the latest
 * confirmation first, the lowest monthly rent first and the highest monthly rent first. Each ends with the default order
 * and then the code, so the order is total and pages never overlap; no other rank exists.
 */
public enum PublicListOrder {
    /** listing-search BR-4, order 1: latest confirmation date, then latest put live, then code ascending. */
    LATEST_CONFIRMED,
    /** listing-search BR-4, order 2: monthly rent ascending, then as {@link #LATEST_CONFIRMED}. */
    RENT_ASC,
    /** listing-search BR-4, order 3: monthly rent descending, then as {@link #LATEST_CONFIRMED}. */
    RENT_DESC
}
