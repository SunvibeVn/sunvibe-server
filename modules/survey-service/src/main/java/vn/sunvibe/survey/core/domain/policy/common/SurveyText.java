package vn.sunvibe.survey.core.domain.policy.common;

import vn.sunvibe.shared.text.PhoneNumberDetector;
import vn.sunvibe.survey.core.domain.exception.common.InvalidSurveyValueException;

import java.text.Normalizer;

/**
 * The one cleaning and checking rule of the free text staff type into survey commands (survey-schedule BR-4, survey-schedule spec
 * A-14, A-24): Unicode NFC and trimmed, inner spaces and line breaks kept; optional text that is blank counts as
 * absent, required text keeps at least one character; a Vietnamese phone number is refused (survey BR-4: no number of
 * a third party), and so is U+0000, which the database cannot store (SV-087). Messages name the field and never quote
 * the text.
 */
public final class SurveyText {

    /**
     * The longest N/A reason, relay basis, and reason or basis of an intake, takeover or correction, in UTF-16 units
     * (survey-checklist spec 4.6, 5.2). A decision and a requalification have their own limits.
     */
    public static final int REASON_MAX = 500;

    /** NFC makes at most four UTF-16 units one (U+1F82 typed as a letter and three marks). */
    private static final int MOST_UNITS_FOR_ONE = 4;

    private SurveyText() {
    }

    /**
     * Required text of 1..max characters without a NUL character or a phone number, cleaned.
     *
     * @throws InvalidSurveyValueException on the field
     */
    public static String require(String field, String value, int max) {
        requireStorable(field, value);
        String text = clean(value, max);
        if (text == null || text.isEmpty() || text.length() > max) {
            throw new InvalidSurveyValueException(field, field + " must be between 1 and " + max + " characters.");
        }
        if (PhoneNumberDetector.containsVietnamesePhoneNumber(text)) {
            throw new InvalidSurveyValueException(field, field + " must not contain a phone number.");
        }
        return text;
    }

    /**
     * Refuses U+0000, which PostgreSQL takes neither in a stored text nor in a query parameter (SV-087): the answer is a
     * 400 on the field, not a database error. Null passes.
     *
     * @throws InvalidSurveyValueException on the field
     */
    public static void requireStorable(String field, String value) {
        if (value != null && value.indexOf('\u0000') >= 0) {
            throw new InvalidSurveyValueException(field, field + " must not contain a NUL character.");
        }
    }

    /**
     * Optional text: null when absent or blank, else as {@link #require}.
     *
     * @throws InvalidSurveyValueException on the field
     */
    public static String optional(String field, String value, int max) {
        String text = clean(value, max);
        return text == null || text.isEmpty() ? null : require(field, text, max);
    }

    /**
     * Text the system copies from another command that already checked it (a hold note, a close reason): cleaned,
     * blank is absent, no phone rule. Longer than max is a bug.
     */
    public static String system(String value, int max) {
        String text = clean(value, max);
        if (text == null || text.isEmpty()) {
            return null;
        }
        if (text.length() > max) {
            throw new IllegalArgumentException("System text is longer than " + max + " characters.");
        }
        return text;
    }

    /**
     * The text in NFC and trimmed; null stays null. A text that no normalisation brings down to max comes back trimmed
     * only, still longer than max: the caller refuses it on its length.
     */
    public static String clean(String value, int max) {
        if (value == null) {
            return null;
        }
        String text = value.strip();
        return text.length() > MOST_UNITS_FOR_ONE * max ? text
                : Normalizer.normalize(text, Normalizer.Form.NFC).strip();
    }
}
