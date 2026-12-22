package vn.sunvibe.listing.core.application.exception;

import java.io.Serial;

/**
 * A photo command refused by a rule or by the photo's state, with its status and its stable code, the reason's name
 * (listing-publish E06-S11 spec 4.2 to 4.4, 4.7; E06-S13 spec 4.5). No message quotes a value of the request or of a row.
 */
public final class ListingPhotoRefusedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** Why the command was refused: the name is the error code. */
    public enum Reason {
        /** listing-publish US-3 AC-1, E-7: E05 answers for the unit, and it may not be advertised at all now. */
        ADVERTISING_RIGHT_OFF(409, "This unit may not be advertised now."),
        /** listing-publish US-3 AC-1, BR-5: the unit's current permission does not allow listing photos. */
        PHOTO_PERMISSION_OFF(409, "Listing photos of this unit are not permitted now."),
        /** listing-publish US-3 AC-1, BR-5: it does not allow photos of the outside. */
        EXTERIOR_PERMISSION_OFF(409, "Photos of the outside of this unit are not permitted now."),
        /** listing-publish US-3 AC-4, BR-5: at most 20 photos per revision. */
        PHOTO_LIMIT_REACHED(409, "The revision has the most photos allowed."),
        /** The name and status of a {@code PhotoDetailsException}'s answer; never thrown with this exception. */
        PHOTO_DETAILS_REFUSED(422, "The photo's details are not accepted."),
        MEDIA_UPLOAD_DISABLED(409, "Photo uploads are switched off."),
        /** ADR-013 decision 2: listing takes no new photo while its photos cannot be checked, stored or deleted. */
        MEDIA_INTAKE_PAUSED(503, "Photo uploads are paused. Try again later.", 60),
        IDEMPOTENCY_KEY_REUSED(409, "This upload key was already used for another photo."),
        MEDIA_CONTENT_ALREADY_RECEIVED(409, "This photo already received its bytes."),
        MEDIA_UPLOAD_EXPIRED(409, "This photo waited too long for its bytes. Add it again."),
        MEDIA_UPLOAD_IN_PROGRESS(409, "This photo is being uploaded."),
        /** ADR-013 decision 1, listing-publish BR-5: a survey photo never becomes a listing photo. */
        PHOTO_SAME_AS_SURVEY(409, "This file is a survey photo and cannot be used in a listing."),
        /** listing-publish BR-5: one file shows one property; which other listing has it is not said. */
        PHOTO_SAME_AS_OTHER_PROPERTY(409, "This file was already added to a listing of another property."),
        /** listing-publish US-3 AC-4: an arrangement names every photo the Draft holds now, and no other. */
        PHOTO_LIST_CHANGED(409, "The photos of the revision changed. Read them again."),
        /** listing-publish BR-5: the file is a photo that broke the photo rules; which photo it is is not said. */
        PHOTO_NOT_REUSABLE(409, "This file belongs to a photo that may not be used again."),
        /** listing-publish BR-7: a return names only photos of the revision it decides; which id is not one is not said. */
        PHOTO_NOT_IN_REVISION(422, "A photo named is not one of this revision."),
        /** ADR-011 decision 2: a photo has images to show only once it is READY and while the store holds them. */
        MEDIA_NOT_AVAILABLE(409, "This photo has no image to show."),
        /** ADR-011 decision 2: the stop for an incident, {@code app.listing.media.serving-enabled}. */
        MEDIA_SERVING_DISABLED(503, "Photos are not shown now. Try again later.", 60);

        private final int status;
        private final String message;
        private final Integer retryAfterSecondsOrNull;

        Reason(int status, String message) {
            this(status, message, null);
        }

        Reason(int status, String message, Integer retryAfterSecondsOrNull) {
            this.status = status;
            this.message = message;
            this.retryAfterSecondsOrNull = retryAfterSecondsOrNull;
        }

        public int status() {
            return status;
        }

        public String message() {
            return message;
        }

        /** The seconds after which the same request may be sent again; null when waiting alone changes nothing. */
        public Integer retryAfterSecondsOrNull() {
            return retryAfterSecondsOrNull;
        }
    }

    private final Reason reason;

    public ListingPhotoRefusedException(Reason reason) {
        super(reason.message());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
