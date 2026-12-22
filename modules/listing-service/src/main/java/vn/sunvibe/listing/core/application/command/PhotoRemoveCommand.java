package vn.sunvibe.listing.core.application.command;

/**
 * Take a photo out of a Draft (listing-publish US-3, BR-5; E06-S11 spec 4.4, E06-S13 spec 4.4).
 *
 * @param revisionNoOrNull the revision named in the path; null when the path did not name a well-formed number
 * @param breaksRules      whether the Sale says the photo breaks the photo rules, so it is never used again
 */
public record PhotoRemoveCommand(String listingId, Integer revisionNoOrNull, String photoId, boolean breaksRules) {

    /** A removal that says nothing against the photo. */
    public PhotoRemoveCommand(String listingId, Integer revisionNoOrNull, String photoId) {
        this(listingId, revisionNoOrNull, photoId, false);
    }
}
