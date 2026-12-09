package vn.sunvibe.listing.core.domain.model.report;

import vn.sunvibe.listing.core.domain.exception.ListingReportValueException;

import java.util.regex.Pattern;

/**
 * The phone or e-mail a reporter leaves to be called back about a report (listing-detail BR-11; E07-S2 spec E07S2-D8,
 * D3). A value with {@code @} is an e-mail, kept as typed; any other value is a Vietnamese phone, kept as {@code +84}
 * and 9 digits. The value is personal data: never logged, never returned (listing BR-13).
 *
 * @param type  the form of the contact
 * @param value the stored value: {@code +84} and 9 digits, or the e-mail as typed
 */
public record ReporterContact(ReporterContactType type, String value) {

    /** The longest e-mail taken, in UTF-16 units: {@code contact_value} is VARCHAR(254). */
    public static final int MAX_EMAIL_LENGTH = 254;

    private static final String FIELD = "contact";

    // acquisition's phone rule (PhoneNumber), copied because a feature module never depends on another (ADR-009, spec
    // E07S2-D3): spaces and . - ( ) are ignored, then a national 0 or +84, then 9 digits; 84 without + is refused.
    // ReporterPhoneParityTest in app holds both rules to the same answers.
    private static final Pattern PHONE_SEPARATORS = Pattern.compile("[\\s.\\-()]");
    private static final Pattern PHONE_FORMAT = Pattern.compile("^(0|\\+84)[1-9][0-9]{8}$");

    // One character class that Java and JavaScript read the same, so the browser and the server agree (E07S2-D8): a
    // local part of 1 to 64 characters, one @, then at least two dot-separated labels; no space or control character.
    private static final Pattern EMAIL_FORMAT =
            Pattern.compile("^[^@\\x00-\\x20\\x7F]{1,64}@[^@.\\x00-\\x20\\x7F]+(\\.[^@.\\x00-\\x20\\x7F]+)+$");

    public ReporterContact {
        if (type == null || value == null) {
            throw new IllegalArgumentException("a contact needs its type and value");
        }
    }

    /**
     * The contact of a stripped, non-blank text, or a {@link ListingReportValueException} on {@code contact} when the
     * text is neither a well-formed e-mail nor a Vietnamese phone.
     */
    public static ReporterContact parse(String raw) {
        if (raw == null) {
            throw new ListingReportValueException(FIELD);
        }
        if (raw.indexOf('@') >= 0) {
            if (raw.length() > MAX_EMAIL_LENGTH || !EMAIL_FORMAT.matcher(raw).matches()) {
                throw new ListingReportValueException(FIELD);
            }
            return new ReporterContact(ReporterContactType.EMAIL, raw);
        }
        String phone = PHONE_SEPARATORS.matcher(raw).replaceAll("");
        if (!PHONE_FORMAT.matcher(phone).matches()) {
            throw new ListingReportValueException(FIELD);
        }
        return new ReporterContact(ReporterContactType.PHONE, "+84" + phone.substring(phone.length() - 9));
    }

    /** listing BR-13: the value never reaches a log through this text. */
    @Override
    public String toString() {
        return "ReporterContact[type=" + type + "]";
    }
}
