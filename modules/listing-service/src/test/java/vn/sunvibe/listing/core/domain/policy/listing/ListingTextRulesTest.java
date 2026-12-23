package vn.sunvibe.listing.core.domain.policy.listing;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import vn.sunvibe.listing.core.domain.model.listing.RevisionRule;

import java.text.Normalizer;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The machine check of a listing's public text (listing-publish BR-2, E-4; listing BR-10, BR-11; E06-S2 spec E06S2-D8,
 * plan E06S2-P9): the test vectors of E06S2-D8, verbatim, special characters written as escapes.
 */
class ListingTextRulesTest {

    /** E06S2-D8, refused: the first list (23 vectors). */
    static Stream<String> refusedPhoneVectors() {
        return Stream.concat(Stream.of(
                "0905.123.456",
                "0905 123 456",
                "0905-123-456",
                "090 5123 456",
                "+84 905 123 456",
                "84.905.123.456",
                "(028) 3823 4567",
                "Tầng 3 0905 123 456",
                "0905.12.10.26",
                "0905-12-10-26",
                "0912.03.2025",
                "0905 - 123 - 456",
                "0905 . 123 . 456",
                "0905–123–456",
                "0905—123—456",
                "0905−123−456",
                "0905·123·456",
                "0905 - - - 123 - 456",
                "0905      123 456",
                "0905\n123\n456",
                "0905\u00A0123\u00A0456",
                "liên hệ ０９０５１２３４５６",
                "0905 123\u200B456"), separatorVectors());
    }

    /** E06S2-D8, refused: one vector per other kind of separator (15 vectors). */
    static Stream<String> separatorVectors() {
        return Stream.of(
                "0905_123_456",
                "0905*123*456",
                "0905+123+456",
                "0905:123:456",
                "0905;123;456",
                "0905~123~456",
                "0905|123|456",
                "0905#123#456",
                "0905=123=456",
                "0905'123'456",
                "\"0905\"123\"456\"",
                "0905★123★456",
                "0905🙂123🙂456",
                "0905́123 456",
                "٠٩٠٥١٢٣٤٥٦");
    }

    /** E06S2-D8, not refused by the phone rule (12 vectors). */
    static Stream<String> notRefusedVectors() {
        return Stream.of(
                "8.500.000 đồng/tháng",
                "cọc 2 tháng",
                "30 m2",
                "30 m²",
                "01/12/2026",
                "01/12/2026 09:00",
                "từ 01/12/2026 đến 01/12/2027",
                "2020-2024",
                "tầng 3, phòng 302",
                "từ 8:00 đến 17:30",
                "giờ giấc 06:00 - 23:00",
                "giảm 50% phí");
    }

    /** E06S2-D8, refused on purpose: the accepted over-matches (6 vectors). */
    static Stream<String> acceptedOverMatches() {
        return Stream.of(
                "trống từ 06.11.2026 09:00",
                "01.12.2026 - 01.12.2027",
                "8.500.000 - 9.000.000 đồng",
                "8.500.000 + 500.000 đồng",
                "120.000.000.000",
                "phòng 101 - 102 - 103 - 104");
    }

    /** E06S2-D8, not refused: the stated limits the reviewer catches (5 vectors). */
    static Stream<String> statedLimits() {
        return Stream.of(
                "0905/123/456",
                "0905,123,456",
                "0905a123b456",
                "o905 123 456",
                "không chín không năm một hai ba bốn năm sáu");
    }

    /** listing BR-11's ten phrases, "100 %", the eight unaccented forms and an all-capitals one. */
    static Stream<String> forbiddenPhrases() {
        return Stream.of(
                "đã kiểm chứng",
                "đã xác minh",
                "xác thực",
                "verified",
                "chính chủ",
                "uy tín",
                "an toàn",
                "đảm bảo",
                "cam kết",
                "100%",
                "100 %",
                "chinh chu",
                "uy tin",
                "an toan",
                "dam bao",
                "cam ket",
                "da kiem chung",
                "da xac minh",
                "xac thuc",
                "CHÍNH CHỦ");
    }

    @Test
    void vectorLists_haveTheSpecsCounts() {
        assertEquals(38, refusedPhoneVectors().count());
        assertEquals(12, notRefusedVectors().count());
        assertEquals(6, acceptedOverMatches().count());
        assertEquals(5, statedLimits().count());
        assertEquals(20, forbiddenPhrases().count());
    }

    @ParameterizedTest
    @MethodSource("refusedPhoneVectors")
    void broken_refusedPhoneVectors_phoneNumber(String vector) {
        assertTrue(ListingTextRules.broken(vector).contains(RevisionRule.PHONE_NUMBER));
        assertTrue(ListingTextRules.broken("Phòng đẹp, liên hệ " + vector + " nhé")
                .contains(RevisionRule.PHONE_NUMBER));
    }

    @ParameterizedTest
    @MethodSource("notRefusedVectors")
    void broken_notRefusedVectors_noPhoneNumber(String vector) {
        assertFalse(ListingTextRules.broken(vector).contains(RevisionRule.PHONE_NUMBER));
    }

    @ParameterizedTest
    @MethodSource("acceptedOverMatches")
    void broken_acceptedOverMatches_phoneNumber(String vector) {
        assertTrue(ListingTextRules.broken(vector).contains(RevisionRule.PHONE_NUMBER));
    }

    @ParameterizedTest
    @MethodSource("statedLimits")
    void broken_statedLimits_noPhoneNumber(String vector) {
        assertFalse(ListingTextRules.broken(vector).contains(RevisionRule.PHONE_NUMBER));
    }

    @Test
    void broken_email_emailOnly() {
        assertEquals(EnumSet.of(RevisionRule.EMAIL), ListingTextRules.broken("nhatro@gmail.com"));
        assertEquals(EnumSet.of(RevisionRule.EMAIL), ListingTextRules.broken("Liên hệ NhaTro@Gmail.com nhé"));
    }

    @Test
    void broken_links_link() {
        for (String text : List.of("www.abc.vn", "https://x", "nha-tro-abc.com", "facebook.com/abc", "HTTP://X.Y")) {
            assertTrue(ListingTextRules.broken(text).contains(RevisionRule.LINK), text);
        }
    }

    /** What reads as an e-mail address, and what does not, whatever stands around it. */
    @Test
    void broken_emailForms_sameVerdict() {
        for (String text : List.of("a@b.c", "a@b.c.d.e.vn", "x a@b-c.vn.", "%@b.vn", "-@-.-", "a@@b.vn c@d.e", "đ@é.ư",
                "a@b.c@d", "a@b..c d@e.f", "a@b.c..d", "ａ@ｂ．ｃ", "a@\u33C2",
                "+@b.vn", "_@b.vn", ".@b.vn", "1@b.vn", "a@1.vn", "a@b.1")) {
            assertTrue(ListingTextRules.broken(text).contains(RevisionRule.EMAIL), text);
        }
        for (String text : List.of("a@b", "@b.vn", "a @b.vn", "a@ b.vn", "a@.vn", "a@b.", "a@b..vn", "a@b_c.vn", "(@b.vn",
                "a@b .vn", "a@b,c.vn")) {
            assertFalse(ListingTextRules.broken(text).contains(RevisionRule.EMAIL), text);
        }
    }

    /** What reads as a link, and what does not: the first labels of a host, its ending and the character before it. */
    @Test
    void broken_linkForms_sameVerdict() {
        for (String text : List.of("a.vn", "a.b.c.d.vn", "a.vn.b", "a.vn-b", "a.vn_b", "a.vn..", "a.vn/b", "(a.co)", "-.vn",
                "a.vnx.com", "a.b..c d.vn", "a..b,c.vn", "đ.é.vn", "a.me.b", "1.vn", "www.\u0301", "http://-", "x@ a.vn",
                "a.b1.vn", "a.b-c.vn")) {
            assertTrue(ListingTextRules.broken(text).contains(RevisionRule.LINK), text);
        }
        for (String text : List.of("a.vnx", "a.vn1", "a.vnđ", "a..vn", ".vn", ".a.vn", "_a.vn", "a@b.vn", "a@b.c.vn",
                "a_b.vn", "a. vn", "a .vn", "vn", "com.a", "www. a", "http:// a", "\u33C2",
                "_1a.vn", "_-a.vn")) {
            assertFalse(ListingTextRules.broken(text).contains(RevisionRule.LINK), text);
        }
    }

    @Test
    void broken_everyListedEnding_link() {
        for (String ending : List.of("vn", "com", "net", "org", "info", "biz", "me", "io", "co", "asia", "xyz", "online",
                "site", "top", "shop", "app", "link")) {
            assertEquals(EnumSet.of(RevisionRule.LINK), ListingTextRules.broken("a." + ending), ending);
            assertEquals(EnumSet.of(RevisionRule.LINK), ListingTextRules.broken("a.b." + ending + "."), ending);
            assertFalse(ListingTextRules.broken("a." + ending + "1").contains(RevisionRule.LINK), ending);
        }
    }

    /** The longest description, in characters that count more than once in the copy, gets its verdict. */
    @Test
    void broken_longestDescription_verdict() {
        String wide = "\u33C2";
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertEquals(EnumSet.noneOf(RevisionRule.class), ListingTextRules.broken(wide.repeat(3000)));
            assertEquals(EnumSet.of(RevisionRule.EMAIL), ListingTextRules.broken("a@" + wide.repeat(2998)));
            assertEquals(EnumSet.of(RevisionRule.LINK), ListingTextRules.broken(wide.repeat(2998) + "vn"));
        });
    }

    @Test
    void broken_decimalsAndPrices_noLink() {
        for (String text : List.of("8.500.000", "25,5 m2", "Q.1")) {
            assertFalse(ListingTextRules.broken(text).contains(RevisionRule.LINK), text);
        }
    }

    @Test
    void broken_handles_socialHandle() {
        for (String text : List.of("@nhatro.abc", "zalo", "Zalo: nhatro", "FB", "facebook.com/abc")) {
            assertTrue(ListingTextRules.broken(text).contains(RevisionRule.SOCIAL_HANDLE), text);
        }
        assertTrue(ListingTextRules.broken("facebook.com/abc").contains(RevisionRule.LINK));
    }

    @Test
    void broken_wordInsideAnother_noSocialHandle() {
        for (String text : List.of("fbi", "zalovn")) {
            assertFalse(ListingTextRules.broken(text).contains(RevisionRule.SOCIAL_HANDLE), text);
        }
    }

    @ParameterizedTest
    @MethodSource("forbiddenPhrases")
    void broken_forbiddenPhrases_forbiddenWord(String phrase) {
        assertTrue(ListingTextRules.broken(phrase).contains(RevisionRule.FORBIDDEN_WORD));
        assertTrue(ListingTextRules.broken("Nhà " + phrase + " nhé.").contains(RevisionRule.FORBIDDEN_WORD));
    }

    @Test
    void broken_accentedLookalike_noForbiddenWord() {
        for (String text : List.of("ăn toàn", "bảo đảm", "Phòng 1000% đẹp")) {
            assertFalse(ListingTextRules.broken(text).contains(RevisionRule.FORBIDDEN_WORD), text);
        }
    }

    /** An emoji written with its variation selector is ordinary text. */
    @Test
    void broken_emojiWithVariationSelector_verdictOfTheText() {
        for (String text : List.of("Phòng đẹp \u2764\uFE0F gần chợ", "\u2600\uFE0F Có cửa sổ, 2\uFE0F\u20E3 phòng ngủ",
                "\u2714\uFE0F Giá 8.500.000 đồng\u2764\uFE0F", "Giờ giấc tự do\u2764\uFE0F.Gần chợ")) {
            assertEquals(EnumSet.noneOf(RevisionRule.class), ListingTextRules.broken(text), text);
        }
        assertEquals(EnumSet.of(RevisionRule.PHONE_NUMBER), ListingTextRules.broken("\u260E\uFE0F 0905 123 456"));
        assertEquals(EnumSet.of(RevisionRule.EMAIL), ListingTextRules.broken("\u2709\uFE0F nhatro@gmail.com"));
        assertEquals(EnumSet.of(RevisionRule.SOCIAL_HANDLE), ListingTextRules.broken("\u2764\uFE0Fzalo\u2764\uFE0F"));
    }

    /** Vietnamese written with combining marks reads as the same words written with composed letters. */
    @Test
    void broken_decomposedVietnamese_sameVerdict() {
        Stream.concat(forbiddenPhrases(), Stream.of("ăn toàn", "bảo đảm", "Phòng trọ mới, sạch sẽ, gần chợ.",
                "Đường Nguyễn Hữu Thọ, có thang máy", "phòng-đẹp.vn", "hộp thư: nhà@trọ.vn")).forEach(text -> {
            String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
            assertEquals(ListingTextRules.broken(text), ListingTextRules.broken(decomposed), text);
        });
    }

    /** The emoji that become letters in NFKC, such as U+2139 and U+2122, from the character data. */
    static Stream<String> emojiThatBecomeLetters() {
        return IntStream.rangeClosed(0x80, Character.MAX_CODE_POINT)
                .filter(Character::isEmoji)
                .mapToObj(Character::toString)
                .filter(emoji -> {
                    String compatible = Normalizer.normalize(emoji, Normalizer.Form.NFKC);
                    return !compatible.equals(emoji) && compatible.codePoints().anyMatch(Character::isLetterOrDigit);
                });
    }

    @Test
    void emojiThatBecomeLetters_holdsTheKnownOnes() {
        assertTrue(emojiThatBecomeLetters().toList().containsAll(List.of("\u2139", "\u2122", "\u24C2", "\u3297")));
    }

    /** A word behind such an emoji and its variation selector is a word of its own; behind the bare sign it is not. */
    @ParameterizedTest
    @MethodSource("emojiThatBecomeLetters")
    void broken_wordBehindAnEmojiThatBecomesALetter_verdictOfTheWord(String emoji) {
        for (String text : List.of(emoji + "\uFE0Fzalo", emoji + "\uFE0F zalo", emoji + "\uFE0F@nhatro",
                emoji + "\uFE0F @nhatro", emoji + " zalo")) {
            assertEquals(EnumSet.of(RevisionRule.SOCIAL_HANDLE), ListingTextRules.broken(text), text);
        }
        assertEquals(EnumSet.of(RevisionRule.FORBIDDEN_WORD), ListingTextRules.broken(emoji + "\uFE0Fan toan"));
        assertEquals(EnumSet.noneOf(RevisionRule.class), ListingTextRules.broken(emoji + "zalo"));
    }

    /** The same for every other sign that becomes a letter or a digit in NFKC, such as U+24D8 and U+2460. */
    @Test
    void broken_wordBehindASignThatBecomesALetter_verdictOfTheWord() {
        List<String> signs = IntStream.rangeClosed(0x80, Character.MAX_CODE_POINT)
                .filter(codePoint -> !Character.isLetterOrDigit(codePoint))
                .mapToObj(Character::toString)
                .filter(sign -> !Normalizer.normalize(sign, Normalizer.Form.NFKC).equals(sign))
                .filter(sign -> Normalizer.normalize(sign, Normalizer.Form.NFKC).codePoints()
                        .anyMatch(Character::isLetterOrDigit))
                .toList();

        assertTrue(signs.containsAll(List.of("\u24D8", "\u2460", "\u00B2", "\u33C2")));
        for (String sign : signs) {
            assertEquals(EnumSet.of(RevisionRule.SOCIAL_HANDLE), ListingTextRules.broken(sign + "\uFE0Fzalo"),
                    Integer.toHexString(sign.codePointAt(0)));
        }
    }

    @Test
    void broken_brailleBlankBetweenWords_verdictOfTheWords() {
        assertEquals(EnumSet.of(RevisionRule.SOCIAL_HANDLE), ListingTextRules.broken("xin\u2800zalo\u2800nha"));
        assertEquals(EnumSet.of(RevisionRule.PHONE_NUMBER), ListingTextRules.broken("0905\u2800123\u2800456"));
    }

    /** Letters, marks and signs next to the ones the copy leaves out or reads as a space. */
    @Test
    void broken_otherCharactersInsideAWord_noSocialHandle() {
        for (String other : List.of("\u034E", "\u0350", "\u115E", "\u1161", "\u17B3", "\u17B6", "\u180A", "\u1810",
                "\u27FF", "\u2801", "\u3163", "\u3165", "\uFF9F", "\uFFA1", "\uFFEF", "\uD807\uDD44", "\uD807\uDD46",
                "\uD807\uDD96", "\uD807\uDD98", "\uDB44\uDC00")) {
            assertEquals(EnumSet.noneOf(RevisionRule.class), ListingTextRules.broken("za" + other + "lo"),
                    Integer.toHexString(other.codePointAt(0)));
        }
    }

    /** An accented or a full width letter is a letter already: what shows nothing goes out behind it as well. */
    @Test
    void broken_markBehindAnyLetterOfAPhrase_forbiddenWord() {
        List<String> phrases = Stream.concat(forbiddenPhrases(), Stream.of("ｕｙ ｔíｎ", "ＣＨÍＮＨ ＣＨỦ")).toList();
        for (String phrase : phrases) {
            for (Normalizer.Form form : List.of(Normalizer.Form.NFC, Normalizer.Form.NFD)) {
                String marked = Normalizer.normalize(phrase, form).codePoints()
                        .mapToObj(codePoint -> Character.toString(codePoint) + "\uFE0F")
                        .collect(Collectors.joining());
                assertEquals(EnumSet.of(RevisionRule.FORBIDDEN_WORD), ListingTextRules.broken(marked), phrase + form);
            }
        }
    }

    /** The braille blank and the Hangul fillers read as the space they look like. */
    @Test
    void broken_characterThatLooksLikeASpace_verdictOfTheTextWithASpace() {
        for (String text : List.of("nhatro@gmail.com", "nha-tro.vn", "xin zalo", "chính chủ", "100%", "0905123456",
                "Phòng trọ mới, gần chợ.")) {
            for (String blank : List.of("\u2800", "\u3164", "\uFFA0", "\u115F", "\u1160")) {
                for (int index = 0; index <= text.length(); index++) {
                    assertEquals(ListingTextRules.broken(new StringBuilder(text).insert(index, ' ').toString()),
                            ListingTextRules.broken(new StringBuilder(text).insert(index, blank).toString()),
                            text + " with " + Integer.toHexString(blank.charAt(0)) + " at " + index);
                }
            }
        }
        for (String blank : List.of("\u2800", "\u3164", "\uFFA0", "\u115F", "\u1160")) {
            assertEquals(EnumSet.of(RevisionRule.SOCIAL_HANDLE), ListingTextRules.broken("xin" + blank + "zalo"));
            assertEquals(EnumSet.of(RevisionRule.PHONE_NUMBER), ListingTextRules.broken("0905" + blank + "123456"));
            assertEquals(ListingTextRules.broken("za lo"), ListingTextRules.broken("za" + blank + "lo"));
            assertEquals(ListingTextRules.broken("abc .vn"), ListingTextRules.broken("abc" + blank + ".vn"));
        }
    }

    /** Characters next to the ones the copy leaves out or reads as a dot. */
    @Test
    void broken_otherMarksAndPunctuation_noLink() {
        for (String text : List.of("abc\u034E.vn", "abc\u0350.vn", "abc\uFE10.vn", "abc\uFDFF.vn", "abc\uFE20.vn",
                "abc\u3001vn", "abc\u3003vn", "Phòng đẹp\u3002Gần chợ\u3002")) {
            assertFalse(ListingTextRules.broken(text).contains(RevisionRule.LINK), text);
        }
    }

    /** The characters that show nothing of their own do not change a verdict, wherever they stand in the text. */
    @Test
    void broken_markInsideAText_verdictOfTheTextWithoutIt() {
        for (String text : List.of("nhatro@gmail.com", "nha-tro.vn", "www.abc", "https://x", "@nhatro.abc", "zalo",
                "chính chủ", Normalizer.normalize("chính chủ", Normalizer.Form.NFD), "100%", "0905 123 456",
                "Phòng trọ mới, gần chợ.")) {
            for (int mark : new int[]{0x034F, 0x17B4, 0x17B5, 0x180B, 0x180C, 0x180D, 0x180E, 0x180F,
                    0x2065, 0xFE00, 0xFE0F, 0xFFF0, 0xFFF8, 0x11D45, 0x11D97, 0xE0000, 0xE0100, 0xE01EF, 0xE0FFF}) {
                for (int index = 0; index <= text.length(); index++) {
                    String marked = new StringBuilder(text).insert(index, Character.toString(mark)).toString();
                    assertEquals(ListingTextRules.broken(text), ListingTextRules.broken(marked),
                            text + " with " + Integer.toHexString(mark) + " at " + index);
                }
            }
        }
    }

    /** The ideographic full stop reads as a dot, in its half width and its vertical form too. */
    @Test
    void broken_ideographicFullStop_readsAsADot() {
        for (String stop : List.of("\u3002", "\uFF61", "\uFE12")) {
            assertEquals(EnumSet.of(RevisionRule.LINK), ListingTextRules.broken("nha-tro" + stop + "vn"));
            assertEquals(EnumSet.of(RevisionRule.EMAIL), ListingTextRules.broken("nhatro@gmail" + stop + "com"));
        }
    }

    @Test
    void broken_null_empty() {
        assertTrue(ListingTextRules.broken(null).isEmpty());
        assertTrue(ListingTextRules.broken("Phòng trọ mới, sạch sẽ, gần chợ.").isEmpty());
    }
}
