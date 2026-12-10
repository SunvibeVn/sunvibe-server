package vn.sunvibe.listing.core.domain.repository;

/**
 * The listing a report names, found by its public code (listing-detail E07-S2 spec E07S2-D7): its id and the number of
 * its live revision, or null when it has none, whatever its state.
 */
public record ReportedListing(String listingId, Integer liveRevisionNoOrNull) {
}
