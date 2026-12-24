package vn.sunvibe.property.core.application.service.intake;

import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.domain.policy.party.LandlordPhoneNormalizer;

import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;

/**
 * What staff type about a landlord, in the form it is stored (property-create paper-owner spec PA-2): Unicode NFC and trimmed.
 * A note never holds the number of an identity document (property-create BR-14, BR-26). A refusal names the field and never
 * quotes the text.
 */
final class LandlordText {

    private static final int MIN_NAME = 2;
    private static final int MAX_NAME = 100;

    /** The code of the paper file, such as HS-2026-00012 (OWNER-PAPER-FILE-2026-12-22). */
    private static final Pattern FILE_REFERENCE = Pattern.compile("HS-20[0-9]{2}-[0-9]{5}");
    private static final Pattern FORMAT_CHARACTERS = Pattern.compile("\\p{Cf}");
    /**
     * What a note may well hold though it has many digits: a file reference, a date (day first or ISO) and a clock time. None
     * of them touches another digit, so no part of a longer number is taken for one.
     */
    private static final Pattern ORDINARY = Pattern.compile("(?<![\\p{L}\\p{N}])(?<!\\p{N}[-./])(?:HS-20[0-9]{2}-[0-9]{5}"
            + "|(?:0?[1-9]|[12][0-9]|3[01])([-./])(?:0?[1-9]|1[0-2])\\1(?:19|20)[0-9]{2}"
            + "|(?:19|20)[0-9]{2}-(?:0[1-9]|1[0-2])-(?:0[1-9]|[12][0-9]|3[01])"
            + "|(?:[01]?[0-9]|2[0-3]):[0-5][0-9])(?![\\p{L}\\p{N}])(?![-./]\\p{N})");
    /** Nine digits or more, also when spaces, dots or dashes split them; or a letter and seven digits, as a passport has. */
    private static final Pattern IDENTITY_NUMBER = Pattern.compile(
            "\\p{Nd}(?:[\\s\\p{Z}\\p{Pd}\\u2212.]*\\p{Nd}){8}|\\p{L}\\p{Nd}{7}");

    private LandlordText() {
    }

    /** As on the paper: 2 to 100 characters, no digit of any script and no control or format character. */
    static String fullName(String raw) {
        String field = "fullName";
        String name = cleaned(field, raw);
        if (name.length() < MIN_NAME || name.length() > MAX_NAME
                || Normalizer.normalize(name, Normalizer.Form.NFKC).codePoints().anyMatch(Character::isDigit)
                || name.codePoints().anyMatch(LandlordText::isNoText)) {
            throw refused(field);
        }
        return name;
    }

    static String phone(String raw) {
        return LandlordPhoneNormalizer.normalize(raw).orElseThrow(() -> refused("phone"));
    }

    static String fileReference(String raw) {
        String field = "fileReference";
        String reference = cleaned(field, raw);
        if (!FILE_REFERENCE.matcher(reference).matches()) {
            throw refused(field);
        }
        return reference;
    }

    static String basis(String raw) {
        String field = "basis";
        String basis = IntakeText.require(field, raw, IntakeText.MAX_REASON);
        String compatible = FORMAT_CHARACTERS.matcher(Normalizer.normalize(basis, Normalizer.Form.NFKC)).replaceAll("");
        if (IDENTITY_NUMBER.matcher(ORDINARY.matcher(compatible).replaceAll("_")).find()) {
            throw refused(field);
        }
        return basis;
    }

    private static String cleaned(String field, String raw) {
        if (raw == null) {
            throw refused(field);
        }
        return Normalizer.normalize(raw, Normalizer.Form.NFC).strip();
    }

    private static boolean isNoText(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.LINE_SEPARATOR,
                 Character.PARAGRAPH_SEPARATOR -> true;
            default -> false;
        };
    }

    private static IntakeRefusedException refused(String field) {
        return new IntakeRefusedException(IntakeError.VALIDATION_FAILED, List.of(field));
    }
}
