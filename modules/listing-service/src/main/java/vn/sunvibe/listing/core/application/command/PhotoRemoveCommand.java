package vn.sunvibe.listing.core.application.command;

/**
 * Take a photo out of a Draft (listing-publish US-3, BR-5; E06-S11 spec 4.4).
 *
 * @param revisionNoOrNull the revision named in the path; null when the path did not name a well-formed number
 */
public record PhotoRemoveCommand(String listingId, Integer revisionNoOrNull, String photoId) {
}
