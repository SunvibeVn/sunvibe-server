package vn.sunvibe.listing.core.application.command;

/**
 * Reinstate an urgently unpublished listing (listing-publish US-8 AC-4; E06-S8 spec E06S8-D3; plan E06S8-P5): the data
 * version the caller read and the note as the request carries it. The text names no note (listing BR-2).
 */
public record ListingReinstateCommand(String listingId, long dataVersion, String note) {

    @Override
    public String toString() {
        return "ListingReinstateCommand[" + listingId + ", " + dataVersion + "]";
    }
}
