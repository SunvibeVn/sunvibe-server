package vn.sunvibe.listing.core.application.query;

import vn.sunvibe.listing.core.domain.model.listing.ListingState;

/**
 * What a stop command answers (listing-publish E06-S8 spec section 4, E06S8-D5, D6): the listing's state after it, the
 * data version its one write moved to, and the revision its try put live, or null.
 */
public record ListingStateChangeResult(String listingId, ListingState state, long dataVersion,
                                       Integer wentLiveRevisionNoOrNull) {
}
