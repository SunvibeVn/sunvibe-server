package vn.sunvibe.listing.core.application.command;

/**
 * Resume a Paused listing (listing-publish US-8 AC-2; E06-S8 spec E06S8-D3: no reason): the data version the caller
 * read.
 */
public record ListingResumeCommand(String listingId, long dataVersion) {
}
