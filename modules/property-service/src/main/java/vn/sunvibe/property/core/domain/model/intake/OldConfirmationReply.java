package vn.sunvibe.property.core.domain.model.intake;

/** What a landlord on paper says about the confirmations that accounts gave before (property-create paper-owner spec 4.7, PL-49). */
public enum OldConfirmationReply {
    /** Those confirmations have no say any more. */
    AGREED,
    /** They keep it. */
    NOT_AGREED,
    /** The checker is not sure any more who said so; nobody was called. */
    IN_DOUBT
}
