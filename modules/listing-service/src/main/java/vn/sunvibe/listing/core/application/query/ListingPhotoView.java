package vn.sunvibe.listing.core.application.query;

import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;

import java.time.Instant;
import java.time.LocalDate;

/**
 * One photo of a revision as staff see it (listing-publish US-3 AC-2; E06-S11 spec 4.1, E06-S12 spec 4.1).
 *
 * @param photographerNameOrNull the photographer's display name; null when the directory does not know them
 * @param uploadDeadlineOrNull   until when the upload of the bytes may start; null once they were received
 * @param rejectionReasonOrNull  why the file was not accepted; set exactly for a rejected photo
 * @param processingDelayed      whether the check of the bytes takes longer than usual, as of the read
 */
public record ListingPhotoView(String photoId, PhotoStatus status, SpaceLabel spaceLabel, String captionOrNull,
                               LocalDate capturedOn, String photographerId, String photographerNameOrNull,
                               Instant addedAt, Instant uploadDeadlineOrNull, long sizeBytes,
                               PhotoRejectionReason rejectionReasonOrNull, boolean processingDelayed) {

    /** listing-publish E06-S11 S11-AC-7: never the caption or a name. */
    @Override
    public String toString() {
        return "ListingPhotoView[photoId=" + photoId + ", status=" + status + "]";
    }
}
