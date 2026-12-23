package vn.sunvibe.survey.core.domain.policy.common;

import org.junit.jupiter.api.Test;
import vn.sunvibe.shared.text.PhoneNumberDetector;
import vn.sunvibe.survey.core.domain.exception.common.InvalidSurveyValueException;

import java.text.Normalizer;
import java.time.Duration;
import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Free text of survey commands (survey-schedule BR-4, spec A-14, A-24). */
class SurveyTextTest {

    @Test
    void optional_blank_isAbsent() {
        assertNull(SurveyText.optional("accessNote", null, 1000));
        assertNull(SurveyText.optional("accessNote", "   \n ", 1000));
    }

    @Test
    void require_cleansAndKeepsInnerLines() {
        assertEquals("Line one\n  café", SurveyText.require("note", "  Line one\n  café  ", 2000));
    }

    /** SV-087: PostgreSQL cannot store U+0000; property-create requalification spec A-6. */
    @Test
    void require_andOptional_nul_isRefusedOnTheField() {
        for (String text : new String[]{"Ly do\u0000", "\u0000", " \u0000 ", "Ly\u0000do"}) {
            assertField("reason", () -> SurveyText.require("reason", text, 500));
            assertField("accessNote", () -> SurveyText.optional("accessNote", text, 500));
        }
    }

    @Test
    void require_blankOrTooLong_isRefusedOnTheField() {
        assertField("reason", () -> SurveyText.require("reason", null, 500));
        assertField("reason", () -> SurveyText.require("reason", "  ", 500));
        assertField("reason", () -> SurveyText.require("reason", "x".repeat(501), 500));
        assertEquals(500, SurveyText.require("reason", "x".repeat(500), 500).length());
    }

    /** The length is that of the stored form: a letter typed as two, three or four characters counts once. */
    @Test
    void require_lengthIsCountedAfterNfc() {
        for (String letter : new String[]{"\u00E9", "\u1EC7", "\u1F82"}) {
            String stored = letter.repeat(500);
            String typed = Normalizer.normalize(stored, Normalizer.Form.NFD);

            assertEquals(stored, SurveyText.require("reason", typed, 500));
            assertEquals(stored, SurveyText.optional("reason", typed, 500));
            assertEquals(stored, SurveyText.system(typed, 500));
            assertField("reason", () -> SurveyText.require("reason", typed + "x", 500));
            assertField("reason", () -> SurveyText.optional("reason", typed + "x", 500));
        }
    }

    /** The space around a text does not count, however much there is. */
    @Test
    void require_spaceAroundTheText_doesNotCount() {
        String space = " \n\t\u2003".repeat(5_000);

        assertEquals("x".repeat(500), SurveyText.require("reason", space + "x".repeat(500) + space, 500));
        assertEquals("Gọi lại", SurveyText.optional("reason", space + "Gọi lại" + space, 500));
        assertNull(SurveyText.optional("reason", space, 500));
        assertField("reason", () -> SurveyText.require("reason", space, 500));
    }

    /** A text far too long gets the answer of one that is a character too long; U+0000 is still named first. */
    @Test
    void require_farTooLong_sameAnswer() {
        String message = "reason must be between 1 and 500 characters.";
        assertEquals(message, refusal("x".repeat(501)));
        assertEquals(message, refusal("x".repeat(100_000)));
        assertEquals("reason must not contain a NUL character.", refusal("x".repeat(100_000) + "\u0000"));
        assertThrows(IllegalArgumentException.class, () -> SurveyText.system("x".repeat(100_000), 500));
    }

    /** The length is checked before the text is normalised; the limit is generous for a slow machine. */
    @Test
    void require_farTooLongDecomposed_isRefusedInTime() {
        String text = "a" + "\u0301".repeat(100_000) + "\u0323".repeat(100_000);

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertEquals(
                "reason must be between 1 and 500 characters.", refusal(text)));
    }

    /**
     * What the early answer to a too long text rests on, for every code point: NFC takes at most three combining marks
     * into the letter before them, and leaves every other one as it is.
     */
    @Test
    void nfc_takesAtMostThreeMarksIntoALetter() {
        for (int point = 0; point <= Character.MAX_CODE_POINT; point++) {
            String one = Character.toString(point);
            boolean combining = SurveyText.isCombining(point);
            int[] parts = Normalizer.normalize(one, Normalizer.Form.NFD).codePoints().toArray();
            long marks = Arrays.stream(parts).filter(SurveyText::isCombining).count();
            String name = Integer.toHexString(point);

            // a mark stands for marks only; anything else starts a new letter, so no mark moves across it
            assertEquals(combining, SurveyText.isCombining(parts[0]), name);
            if (combining) {
                assertEquals(parts.length, marks, name);
            } else {
                assertEquals("\u0345" + Normalizer.normalize(one + "\u0334", Normalizer.Form.NFD),
                        Normalizer.normalize("\u0345" + one + "\u0334", Normalizer.Form.NFD), name);
            }
            // what NFC can leave in a text
            if (Normalizer.isNormalized(one, Normalizer.Form.NFC)) {
                assertTrue(marks <= (combining ? 1 : 3), name);
            }
        }
    }

    /** The rule as it was, without the early answer: the same value or the same refusal for every text. */
    @Test
    void requireOptionalAndSystem_answerAsTheRuleWithoutTheEarlyAnswer() {
        Random random = new Random(444);
        int[][] alphabets = {{'a', 0x0301, 0x0323}, {'a', 'o', 0x0302, 0x0301, 0x0323, 0x031B, ' '},
                {0x0345, 0x0F73, 0x0F71, 0x0F72, 0x0344, 'x'}, {0x1100, 0x1161, 0x11A8, 0x302E, 0x3099, 0x304B},
                {0x09C7, 0x09BE, 0x09D7, 0x0334}, {0x1D157, 0x1D165, 0x1D16E, 0x1F82, 0x03B1, 0x0313, 0x0300, 0x0345},
                {0xD800, 0x0301, 0xDC00, 'a', '\n'}, {'0', '9', 0x0301, ' ', '.'}};
        int refused = 0;
        for (int round = 0; round < 200_000; round++) {
            int[] alphabet = alphabets[round % alphabets.length];
            int max = 1 + random.nextInt(12);
            StringBuilder built = new StringBuilder();
            int length = random.nextInt(5 * max + 2);
            int run = 1 + random.nextInt(6);
            while (built.length() < length) {
                int point = alphabet[random.nextInt(alphabet.length)];
                built.append(Character.toString(point).repeat(1 + random.nextInt(run)));
            }
            String text = built.toString();
            String whole = Normalizer.normalize(text.strip(), Normalizer.Form.NFC).strip();
            boolean tooLong = whole.length() > max;
            boolean phone = !tooLong && PhoneNumberDetector.containsVietnamesePhoneNumber(whole);
            String seen = "max " + max + ": " + text.codePoints().mapToObj(Integer::toHexString).toList();

            if (tooLong || phone) {
                refused++;
                String message = tooLong ? "f must be between 1 and " + max + " characters."
                        : "f must not contain a phone number.";
                assertEquals(message, assertThrows(InvalidSurveyValueException.class,
                        () -> SurveyText.require("f", text, max), seen).getMessage(), seen);
                assertEquals(message, assertThrows(InvalidSurveyValueException.class,
                        () -> SurveyText.optional("f", text, max), seen).getMessage(), seen);
            } else if (!whole.isEmpty()) {
                assertEquals(whole, SurveyText.require("f", text, max), seen);
                assertEquals(whole, SurveyText.optional("f", text, max), seen);
            } else {
                assertNull(SurveyText.optional("f", text, max), seen);
            }
            if (tooLong) {
                assertTrue(SurveyText.clean(text, max).length() > max, seen);
                assertThrows(IllegalArgumentException.class, () -> SurveyText.system(text, max), seen);
            } else {
                assertEquals(whole, SurveyText.clean(text, max), seen);
            }
        }
        assertTrue(refused > 20_000, "refused " + refused);
    }

    /** Many texts of one request that are too long in any form; the limit is generous for a slow machine. */
    @Test
    void require_manyTextsTooLongInAnyForm_areRefusedInTime() {
        String text = "a" + "\u0301".repeat(3_999) + "\u0323".repeat(4_000);

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            for (int i = 0; i < 2_000; i++) {
                assertThrows(InvalidSurveyValueException.class, () -> SurveyText.require("reason", text, 2000));
            }
        });
    }

    private static String refusal(String text) {
        String required = assertThrows(InvalidSurveyValueException.class,
                () -> SurveyText.require("reason", text, 500)).getMessage();
        assertEquals(required, assertThrows(InvalidSurveyValueException.class,
                () -> SurveyText.optional("reason", text, 500)).getMessage());
        return required;
    }

    @Test
    void require_andOptional_refusePhoneNumbers() {
        for (String text : new String[]{"0905 123 456", "+84.905.123.456", "(+84) 905 123 456", "0236 3812 345"}) {
            assertField("accessNote", () -> SurveyText.optional("accessNote", "call " + text, 1000));
            assertField("note", () -> SurveyText.require("note", text, 2000));
        }
        assertEquals("tầng 12, căn 1203", SurveyText.require("accessNote", "tầng 12, căn 1203", 1000));
        assertEquals("K12/5 Lê Duẩn", SurveyText.require("meetingLocation.addressText", "K12/5 Lê Duẩn", 255));
    }

    /** SV-212, spec AC-1 (owner 2026-11-14): a note with a valid date and time is kept. */
    @Test
    void require_noteWithDateAndTime_keepsTheText() {
        assertEquals("Gặp chủ 06.11.2026 09:00", SurveyText.require("note", "Gặp chủ 06.11.2026 09:00", 2000));
    }

    /** SV-212, spec AC-2 (owner 2026-11-14): a mobile number right after a floor number is refused on the field. */
    @Test
    void require_mobileAfterFloorNumber_isRefusedOnTheField() {
        assertField("note", () -> SurveyText.require("note", "Tầng 3 0905 123 456", 2000));
    }

    @Test
    void refusal_messageNeverQuotesTheText() {
        InvalidSurveyValueException ex = assertThrows(InvalidSurveyValueException.class,
                () -> SurveyText.require("note", "secret 0905123456", 2000));
        assertFalse(ex.getMessage().contains("secret"));
    }

    @Test
    void system_keepsAnyTextUpToTheLimit() {
        assertEquals("call 0905 123 456", SurveyText.system(" call 0905 123 456 ", 2000));
        assertNull(SurveyText.system("  ", 2000));
        assertThrows(IllegalArgumentException.class, () -> SurveyText.system("x".repeat(2001), 2000));
    }

    private static void assertField(String field, org.junit.jupiter.api.function.Executable executable) {
        assertEquals(field, assertThrows(InvalidSurveyValueException.class, executable).getField());
    }
}
