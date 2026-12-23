package vn.sunvibe.survey.core.domain.policy.checklist;

import vn.sunvibe.shared.text.PhoneNumberDetector;
import vn.sunvibe.survey.core.domain.policy.common.SurveyText;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The code of a surveyed space: what it may hold, and when two codes are one (survey-checklist US-1 AC-3, SV-248,
 * SV-445). The code is kept as typed, in NFC and trimmed; only {@link #key} folds it. The cases are the table
 * {@code checklist/space-codes.json} of the tests, which is written for the web app's test as well.
 */
final class SpaceCodeRules {

    /** The longest space code. */
    private static final int MAX_CODE = 20;

    /**
     * survey-checklist US-1 AC-3: a space code is 1..20 of these characters, counted in NFC, so that a Sale can type what
     * stands on the door ("Phòng 101"): A-Z with or without Vietnamese marks, digits, space and {@code . _ / -}. The
     * marked letters are listed, not taken as the Latin script: that also holds full-width letters, ligatures and
     * letters that only look like a Vietnamese one.
     */
    private static final Pattern SPACE_CODE = Pattern.compile("[A-Za-z0-9 ._/"
            + "ÀÁÂÃÈÉÊÌÍÒÓÔÕÙÚÝàáâãèéêìíòóôõùúýĂăĐđĨĩŨũƠơƯưẠ-ỹ-]{1," + MAX_CODE + "}");
    private static final Pattern LETTER_OR_DIGIT = Pattern.compile("[\\p{L}\\p{N}]");
    private static final Pattern SPACES = Pattern.compile(" +");
    private static final Pattern SEPARATORS = Pattern.compile("[._/-]");
    /** The five Vietnamese tone marks; the hat, breve and horn make another letter and are not among them. */
    private static final Pattern TONES = Pattern.compile("[\\u0300\\u0301\\u0303\\u0309\\u0323]");
    /** Vowels in a row with their marks, in lower-case NFD. */
    private static final Pattern VOWELS = Pattern.compile("(?:[aeiouy]\\p{M}*)+");

    private SpaceCodeRules() {
    }

    /** The code in NFC and trimmed, or null after its one violation is added. */
    static String check(BodyChecker check, String path, String value) {
        String code = SurveyText.clean(value, MAX_CODE);
        if (code == null || !SPACE_CODE.matcher(code).matches()) {
            check.add(path, path + " must be 1 to 20 of the letters A-Z, with Vietnamese marks or without, digits, space,"
                    + " '.', '_', '/' or '-'.");
            return null;
        }
        if (!LETTER_OR_DIGIT.matcher(code).find()) {
            check.add(path, path + " must hold at least one letter or digit.");
            return null;
        }
        if (holdsPhoneNumber(code)) {
            check.add(path, path + " looks like it holds a phone number: write a shorter code.");
            return null;
        }
        return code;
    }

    /**
     * What two codes are compared by, never stored: lower case, one space for several, and a tone mark after its row of
     * vowels, because "Toà" and "Tòa" are two ways to write one word. Another tone or letter is another code.
     */
    static String key(String code) {
        String oneSpace = SPACES.matcher(code.toLowerCase(Locale.ROOT)).replaceAll(" ");
        return VOWELS.matcher(Normalizer.normalize(oneSpace, Normalizer.Form.NFD))
                .replaceAll(row -> toneLast(row.group()));
    }

    private static String toneLast(String vowels) {
        StringBuilder tones = new StringBuilder();
        TONES.matcher(vowels).results().forEach(tone -> tones.append(tone.group()));
        return TONES.matcher(vowels).replaceAll("") + tones;
    }

    /**
     * In a code every separator stands between digits as a space does, so a room number beside a phone number does not
     * hide it. This finds every number the code as typed holds. Free text keeps the detector's own rule.
     */
    private static boolean holdsPhoneNumber(String code) {
        return PhoneNumberDetector.containsVietnamesePhoneNumber(SEPARATORS.matcher(code).replaceAll(" "));
    }
}
