package vn.sunvibe.listing.core.application.command;

import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;

import java.time.LocalDate;

/**
 * Record a photo of a Draft before its bytes are sent (listing-publish US-3 AC-1, AC-2; E06-S11 spec 4.2).
 *
 * @param revisionNoOrNull the revision named in the path; null when the path did not name a well-formed number
 * @param uploadKey        the caller's own key of this photo: the same request sent again answers the same photo
 * @param captionOrNull    the caption as sent; the service stores its normalized form
 * @param sizeBytes        the size of the file the caller will send
 * @param contentSha256    the SHA-256 of that file, 64 lower-case hex characters
 */
public record PhotoCreateCommand(String listingId, Integer revisionNoOrNull, String uploadKey, String photographerId,
                                 LocalDate capturedOn, SpaceLabel spaceLabel, String captionOrNull,
                                 boolean takenAtUnit, boolean unitUnoccupied, boolean takenWhilePermitted,
                                 long sizeBytes, String contentSha256) {

    /** listing-publish E06-S11 S11-AC-7: the caption never reaches a log through this text. */
    @Override
    public String toString() {
        return "PhotoCreateCommand[listingId=" + listingId + ", revisionNo=" + revisionNoOrNull + "]";
    }
}
