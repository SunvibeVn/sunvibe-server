package vn.sunvibe.listing.core.domain.model.report;

import vn.sunvibe.listing.core.domain.exception.ListingReportValueException;

import java.time.Instant;

/**
 * What a reporter sends, checked without reading any listing (listing-detail BR-11; E07-S2 spec E07S2-D8 to D10): the
 * reason, an optional description, and an optional contact that comes with its consent. The description and the
 * contact are private (listing BR-13): this text never shows them.
 *
 * @param category          the reason of the report
 * @param descriptionOrNull the stripped description, or null when none was typed
 * @param contactOrNull     the parsed contact, or null when none was typed
 * @param consentOrNull     the consent, present exactly when the contact is
 */
public record ListingReportContent(ListingReportCategory category, String descriptionOrNull,
                                   ReporterContact contactOrNull, ListingReportConsent consentOrNull) {

    /** The longest description, in UTF-16 units (Java {@code length()}, JS {@code .length}). */
    public static final int MAX_DESCRIPTION_LENGTH = 1000;

    /** The shortest description of a report for {@link ListingReportCategory#OTHER}, in UTF-16 units. */
    public static final int MIN_OTHER_DESCRIPTION_LENGTH = 20;

    private static final String DESCRIPTION = "description";

    public ListingReportContent {
        if (category == null) {
            throw new IllegalArgumentException("a report needs its category");
        }
        if (!storable(category, descriptionOrNull)) {
            throw new IllegalArgumentException("a report description is stored only in its checked form");
        }
        if ((contactOrNull == null) != (consentOrNull == null)) {
            throw new IllegalArgumentException("a contact is stored with its consent and only with it");
        }
    }

    /**
     * The content of one request at {@code now}. It checks the description, then the contact, then the consent, so one
     * call refuses one field:
     * <ul>
     *   <li>the description is stripped and blank means none; it holds at most {@value #MAX_DESCRIPTION_LENGTH} units,
     *   at least {@value #MIN_OTHER_DESCRIPTION_LENGTH} for {@code OTHER} (which needs one), and no U+0000;</li>
     *   <li>the contact is stripped and blank means none; otherwise it is parsed;</li>
     *   <li>with a contact the consent must be accepted ({@code consent}) for the current sentence
     *   ({@code consent.noticeVersion}); without one it is dropped.</li>
     * </ul>
     */
    public static ListingReportContent of(ListingReportCategory category, String rawDescriptionOrNull,
                                          String rawContactOrNull, Boolean consentAcceptedOrNull,
                                          String noticeVersionOrNull, Instant now) {
        String description = description(category, rawDescriptionOrNull);
        String contactText = blankAsNull(rawContactOrNull);
        if (contactText == null) {
            return new ListingReportContent(category, description, null, null);
        }
        ReporterContact contact = ReporterContact.parse(contactText);
        if (!Boolean.TRUE.equals(consentAcceptedOrNull)) {
            throw new ListingReportValueException("consent");
        }
        return new ListingReportContent(category, description, contact,
                ListingReportConsent.accept(noticeVersionOrNull, now));
    }

    private static String description(ListingReportCategory category, String raw) {
        String text = blankAsNull(raw);
        if (!storable(category, text)) {
            throw new ListingReportValueException(DESCRIPTION);
        }
        return text;
    }

    private static boolean storable(ListingReportCategory category, String text) {
        if (text == null) {
            return category != ListingReportCategory.OTHER;
        }
        if (text.isEmpty() || !text.equals(text.strip()) || text.length() > MAX_DESCRIPTION_LENGTH
                || text.indexOf('\u0000') >= 0) {
            return false;
        }
        return category != ListingReportCategory.OTHER || text.length() >= MIN_OTHER_DESCRIPTION_LENGTH;
    }

    private static String blankAsNull(String raw) {
        if (raw == null) {
            return null;
        }
        String stripped = raw.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    /** listing BR-13: the description and the contact never reach a log through this text. */
    @Override
    public String toString() {
        return "ListingReportContent[category=" + category + "]";
    }
}
