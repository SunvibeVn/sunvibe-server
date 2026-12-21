package vn.sunvibe.listing.core.domain.model.photo;

/**
 * A rule the details of a photo may break beside the machine rules of its caption (listing-publish US-3 AC-2, BR-5;
 * E06-S11 spec 4.2 check 14).
 */
public enum PhotoRule {
    /** Taken after today, Vietnam time. */
    IN_FUTURE,
    /** Taken more than 60 days before today, Vietnam time. */
    TOO_EARLY,
    /** The photographer is not an account that can sign in with a staff role. */
    NOT_ACTIVE_STAFF
}
