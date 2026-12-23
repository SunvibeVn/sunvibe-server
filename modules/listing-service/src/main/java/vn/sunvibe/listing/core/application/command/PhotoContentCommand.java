package vn.sunvibe.listing.core.application.command;

/** Send the bytes of a recorded photo (listing-publish US-3 AC-2; E06-S11 spec 4.3): the ids of the path as sent. */
public record PhotoContentCommand(String listingId, String photoId) {
}
