package vn.sunvibe.listing.core.application.command;

/**
 * Pause a Published listing (listing-publish US-8 AC-1; E06-S8 spec E06S8-D3; plan E06S8-P5): the data version the caller
 * read, the reason group's code and the note as the request carries them; the service reads them into the domain's
 * values. The text names no group and no note (listing BR-2).
 */
public record ListingPauseCommand(String listingId, long dataVersion, String reasonGroup, String note) {

    @Override
    public String toString() {
        return "ListingPauseCommand[" + listingId + ", " + dataVersion + "]";
    }
}
