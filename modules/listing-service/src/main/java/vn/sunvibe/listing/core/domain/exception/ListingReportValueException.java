package vn.sunvibe.listing.core.domain.exception;

/**
 * A report value breaks its rule (listing-detail E07-S2 spec E07S2-D8 to D10): answered 400 {@code VALIDATION_FAILED}
 * with one entry for the named field. The message names the field only, never the value, which may be a phone, an
 * e-mail or free text.
 */
public class ListingReportValueException extends RuntimeException {

    private final String field;

    public ListingReportValueException(String field) {
        super("Listing report value refused: " + field);
        this.field = field;
    }

    /** The request field whose value was refused, such as {@code contact} or {@code consent.noticeVersion}. */
    public String field() {
        return field;
    }
}
