package vn.sunvibe.listing.core.application.command;

/**
 * Urgently unpublish a listing (listing-publish US-8 AC-3; E06-S8 spec E06S8-D3; plan E06S8-P5): the data version the
 * caller read, the safety reason group's code and the note as the request carries them. The text names no group and no
 * note (listing BR-2).
 */
public record ListingTakedownCommand(String listingId, long dataVersion, String reasonGroup, String note) {

    @Override
    public String toString() {
        return "ListingTakedownCommand[" + listingId + ", " + dataVersion + "]";
    }
}
