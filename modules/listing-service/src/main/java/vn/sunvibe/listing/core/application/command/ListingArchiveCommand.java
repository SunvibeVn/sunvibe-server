package vn.sunvibe.listing.core.application.command;

/**
 * Archive a listing (listing-publish US-9 AC-2; E06-S9 spec E06S9-D3; plan E06S9-P5): the data version the caller read,
 * the reason group's code and the note or none as the request carries them; the service reads them into the domain's
 * values. The text names the listing only (listing BR-2).
 */
public record ListingArchiveCommand(String listingId, long dataVersion, String reasonGroup, String noteOrNull) {

    @Override
    public String toString() {
        return "ListingArchiveCommand[" + listingId + ", " + dataVersion + "]";
    }
}
