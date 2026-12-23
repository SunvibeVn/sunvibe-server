package vn.sunvibe.listing.core.domain.policy.listing;

import vn.sunvibe.listing.core.domain.model.listing.RevisionRule;

import java.text.Normalizer;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The machine check of a listing's public text (listing-publish BR-2, E-4; listing BR-10, BR-11; E06-S2 spec E06S2-D8,
 * plan E06S2-P9): the rules a text breaks, never the text that broke them. It reads a copy of the text in NFKC (full
 * width digits and letters become ASCII), without the characters that show nothing of their own, with the
 * ideographic full stop as a dot and every run of white space or blanks as one space, lower-cased for the word rules.
 *
 * <p>The phone rule (listing-publish BR-2: "số điện thoại dưới mọi cách viết bằng số") joins digit groups across any
 * gap of separators: a run of digits reads as a phone number when it holds a 0 with at least nine digits after it, or 84
 * with at least nine digits after it. A letter, a slash or a comma ends a run; every other character between digits
 * (spaces, dots, dashes of every form, brackets, other punctuation, symbols, emoji, combining marks) joins it. No date
 * or time is masked first, so a dotted date range, a price range or a twelve-digit amount is refused too (accepted
 * over-matches). Stated limits that the reviewer catches (listing-publish BR-7 (3)): a number grouped with slashes or
 * commas, a number with a letter among or in place of its digits, a number in words. Listing does not reuse the shared
 * phone detector, which masks dates for staff notes (E06S2-D9).
 */
public final class ListingTextRules {

    private static final int IDEOGRAPHIC_FULL_STOP = 0x3002;

    private static final Pattern PHONE_DIGITS = Pattern.compile("0\\d{9}|84\\d{9}");

    /** One character before the at sign, a label, a dot and one character of the next label are an e-mail address. */
    private static final Pattern EMAIL =
            Pattern.compile("[\\p{L}\\p{Nd}._%+\\-]@[\\p{L}\\p{Nd}\\-]++\\.[\\p{L}\\p{Nd}\\-]");

    private static final String TOP_LEVEL_DOMAIN =
            "(?:vn|com|net|org|info|biz|me|io|co|asia|xyz|online|site|top|shop|app|link)(?![\\p{L}\\p{Nd}])";

    /**
     * A scheme or www., or a host ending in a listed top-level domain; an e-mail's domain is not a second link. The
     * labels before the first such ending are read without going back.
     */
    private static final Pattern LINK = Pattern.compile("(?:https?://|www\\.)\\S"
            + "|(?<![\\p{L}\\p{Nd}@._\\-])[\\p{L}\\p{Nd}\\-]++"
            + "(?:\\.(?!" + TOP_LEVEL_DOMAIN + ")[\\p{L}\\p{Nd}\\-]++)*+\\." + TOP_LEVEL_DOMAIN);

    private static final List<String> PLATFORM_WORDS = List.of("zalo", "facebook", "fb", "messenger", "telegram",
            "viber", "skype", "tiktok", "instagram", "wechat", "whatsapp", "youtube");

    /** An @handle not preceded by a letter or digit (an e-mail is EMAIL), or a platform word as a whole word. */
    private static final Pattern SOCIAL_HANDLE = Pattern.compile("(?<![\\p{L}\\p{Nd}])@[\\p{L}\\p{Nd}._]{2,}"
            + "|" + wholeWords(PLATFORM_WORDS));

    /**
     * listing BR-11's claims, matched as whole phrases on the lower-cased copy, and the same phrases written without any
     * diacritic, matched only where the text carries none ("ăn toàn" is not "an toan").
     */
    private static final List<String> FORBIDDEN_PHRASES = List.of(
            "đã kiểm chứng", "đã xác minh", "xác thực", "verified", "chính chủ", "uy tín", "an toàn", "đảm bảo",
            "cam kết",
            "da kiem chung", "da xac minh", "xac thuc", "chinh chu", "uy tin", "an toan", "dam bao", "cam ket");

    private static final Pattern FORBIDDEN_WORD = Pattern.compile(wholeWords(FORBIDDEN_PHRASES)
            + "|(?<![\\p{Nd}.,])100 ?%");

    private ListingTextRules() {
    }

    /** The machine rules the text breaks, in {@link RevisionRule} order; none for no text. */
    public static Set<RevisionRule> broken(String textOrNull) {
        Set<RevisionRule> broken = EnumSet.noneOf(RevisionRule.class);
        if (textOrNull == null) {
            return broken;
        }
        String copy = copyOf(textOrNull);
        if (holdsPhoneNumber(copy)) {
            broken.add(RevisionRule.PHONE_NUMBER);
        }
        String lower = copy.toLowerCase(Locale.ROOT);
        if (EMAIL.matcher(lower).find()) {
            broken.add(RevisionRule.EMAIL);
        }
        if (LINK.matcher(lower).find()) {
            broken.add(RevisionRule.LINK);
        }
        if (SOCIAL_HANDLE.matcher(lower).find()) {
            broken.add(RevisionRule.SOCIAL_HANDLE);
        }
        if (FORBIDDEN_WORD.matcher(lower).find()) {
            broken.add(RevisionRule.FORBIDDEN_WORD);
        }
        return broken;
    }

    /**
     * NFKC, without U+200B to U+200D, U+2060 and U+FEFF, every run of white space as one space, U+3002 as a dot. The
     * characters of {@link #isUnseen} go first and the ones of {@link #looksLikeASpace} become a space first, so that a
     * letter and the accent behind an unseen character are composed.
     */
    private static String copyOf(String text) {
        String compatible = Normalizer.normalize(withoutUnseen(text), Normalizer.Form.NFKC);
        StringBuilder copy = new StringBuilder(compatible.length());
        boolean inSpace = false;
        for (int index = 0; index < compatible.length(); ) {
            int codePoint = compatible.codePointAt(index);
            index += Character.charCount(codePoint);
            if (isInvisible(codePoint)) {
                continue;
            }
            if (Character.isWhitespace(codePoint) || Character.getType(codePoint) == Character.SPACE_SEPARATOR) {
                if (!inSpace) {
                    copy.append(' ');
                }
                inSpace = true;
                continue;
            }
            inSpace = false;
            copy.appendCodePoint(codePoint == IDEOGRAPHIC_FULL_STOP ? '.' : codePoint);
        }
        return copy.toString();
    }

    /**
     * The text without the characters of {@link #isUnseen} and with a space for the ones of {@link #looksLikeASpace}. A
     * character directly behind a sign that becomes a letter or a digit in NFKC stays: it keeps that letter apart from
     * the next word.
     */
    private static String withoutUnseen(String text) {
        StringBuilder seen = new StringBuilder(text.length());
        boolean behindLetterSign = false;
        for (int index = 0; index < text.length(); ) {
            int codePoint = text.codePointAt(index);
            index += Character.charCount(codePoint);
            if (looksLikeASpace(codePoint)) {
                seen.append(' ');
            } else if (behindLetterSign || !isUnseen(codePoint)) {
                seen.appendCodePoint(codePoint);
            }
            behindLetterSign = becomesALetter(codePoint);
        }
        return seen.toString();
    }

    /**
     * A sign such as U+2122 or U+2460, which NFKC writes with letters or digits. A letter in another form, accented or
     * of full width, is no sign; the emoji U+2139 is one, though its category is a letter.
     */
    private static boolean becomesALetter(int codePoint) {
        if (codePoint < 0x80 || (Character.isLetterOrDigit(codePoint) && !Character.isEmoji(codePoint))) {
            return false;
        }
        String sign = Character.toString(codePoint);
        String compatible = Normalizer.normalize(sign, Normalizer.Form.NFKC);
        return !compatible.equals(sign) && compatible.codePoints().anyMatch(Character::isLetterOrDigit);
    }

    /**
     * Each code point is a digit (category Nd, any script), a letter (category L), a run breaker ('/' or ',') or a
     * separator (everything else). A digit run is ended by a letter or a run breaker only.
     */
    private static boolean holdsPhoneNumber(String copy) {
        StringBuilder digits = new StringBuilder();
        for (int index = 0; index < copy.length(); ) {
            int codePoint = copy.codePointAt(index);
            index += Character.charCount(codePoint);
            if (Character.getType(codePoint) == Character.DECIMAL_DIGIT_NUMBER) {
                digits.append(Character.digit(codePoint, 10));
            } else if (Character.isLetter(codePoint) || codePoint == '/' || codePoint == ',') {
                if (readsAsPhoneNumber(digits)) {
                    return true;
                }
                digits.setLength(0);
            }
        }
        return readsAsPhoneNumber(digits);
    }

    private static boolean readsAsPhoneNumber(CharSequence digits) {
        return digits.length() >= 10 && PHONE_DIGITS.matcher(digits).find();
    }

    private static boolean isInvisible(int codePoint) {
        return (codePoint >= 0x200B && codePoint <= 0x200D) || codePoint == 0x2060 || codePoint == 0xFEFF;
    }

    /**
     * Characters that show nothing of their own: the combining grapheme joiner, two Khmer vowels, the Mongolian
     * selectors and vowel separator, the variation selectors, two Gondi signs and the code points that Unicode reserves
     * for such characters (U+2065, U+FFF0 to U+FFF8, U+E0000 to U+E0FFF).
     */
    private static boolean isUnseen(int codePoint) {
        return codePoint == 0x034F
                || codePoint == 0x17B4 || codePoint == 0x17B5
                || (codePoint >= 0x180B && codePoint <= 0x180F)
                || codePoint == 0x2065
                || (codePoint >= 0xFE00 && codePoint <= 0xFE0F)
                || (codePoint >= 0xFFF0 && codePoint <= 0xFFF8)
                || codePoint == 0x11D45 || codePoint == 0x11D97
                || (codePoint >= 0xE0000 && codePoint <= 0xE0FFF);
    }

    /** The braille blank and the Hangul fillers: no white space, but drawn as a blank. */
    private static boolean looksLikeASpace(int codePoint) {
        return codePoint == 0x2800 || codePoint == 0x115F || codePoint == 0x1160 || codePoint == 0x3164
                || codePoint == 0xFFA0;
    }

    /** The words or phrases, each literally, as a whole between characters that are neither letters nor digits. */
    private static String wholeWords(List<String> phrases) {
        return "(?<![\\p{L}\\p{Nd}])(?:"
                + phrases.stream()
                .map(phrase -> Pattern.quote(Normalizer.normalize(phrase, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)))
                .collect(Collectors.joining("|"))
                + ")(?![\\p{L}\\p{Nd}])";
    }
}
