package vn.sunvibe.shared.text;

import org.junit.jupiter.api.Test;

import java.text.Normalizer;
import java.time.Duration;
import java.util.Random;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Vietnamese phone numbers in staff free text (survey-schedule spec A-14, W15-7 vectors). */
class PhoneNumberDetectorTest {

    @Test
    void containsVietnamesePhoneNumber_phoneWrittenInAnyCommonWay_isDetected() {
        for (String text : new String[]{"0905 123 456", "+84.905.123.456", "(+84) 905 123 456", "84905123456",
                "0236 3812 345", "gọi 0905-123-456 nhé", "(0236) 3812-345", "SĐT:0905123456."}) {
            assertTrue(PhoneNumberDetector.containsVietnamesePhoneNumber(text), text);
        }
    }

    /** Text pasted from a web page, a document or a phone's contacts often carries no-break spaces or wide digits. */
    @Test
    void containsVietnamesePhoneNumber_unicodeSpacesOrFullwidthDigits_isDetected() {
        for (String text : new String[]{"0905 123 456", "0905 123 456", "0905 123 456",
                "０９０５１２３４５６", "gọi +84 905 123 456"}) {
            assertTrue(PhoneNumberDetector.containsVietnamesePhoneNumber(text), text);
        }
    }

    /** Editors turn " - " between numbers into an en dash; invisible characters can sit between the digits. */
    @Test
    void containsVietnamesePhoneNumber_unicodeDashesOrInvisibleCharacters_isDetected() {
        for (String text : new String[]{"0905–123–456", "0905 – 123 – 456", "0905‑123‑456",
                "0905—123—456", "0905−123−456", "0905​123​456", "0905­123­456",
                "0905⁠123⁠456"}) {
            assertTrue(PhoneNumberDetector.containsVietnamesePhoneNumber(text), text);
        }
        assertFalse(PhoneNumberDetector.containsVietnamesePhoneNumber("giá 15 000 000 đồng"));
        assertFalse(PhoneNumberDetector.containsVietnamesePhoneNumber("25–10–2026"));
    }

    @Test
    void containsVietnamesePhoneNumber_addressesDatesAndBlank_areNotPhones() {
        for (String text : new String[]{"tầng 12, căn 1203", "K12/5 Lê Duẩn", "25-10-2026", "", "   ",
                "giá 15 000 000 đồng", "0905 123 45", "10:00 - 11:30"}) {
            assertFalse(PhoneNumberDetector.containsVietnamesePhoneNumber(text), text);
        }
        assertFalse(PhoneNumberDetector.containsVietnamesePhoneNumber(null));
    }

    @Test
    void containsVietnamesePhoneNumber_longerDigitRun_isNotAPhone() {
        assertFalse(PhoneNumberDetector.containsVietnamesePhoneNumber("mã 1090512345678"));
    }

    /**
     * Pin rows P-1 to P-10 of the SV-212 vector table (survey-schedule phone detector spec 2026-11-15, section 5):
     * amounts, space codes, times and dates that are not numbers, and the numbers that are, keep their answer.
     */
    @Test
    void containsVietnamesePhoneNumber_amountsCodesAndTimes_keepTodaysAnswer() {
        for (String text : new String[]{"giá 15.000.000 đồng", "1.250.000", "T3-01.05", "từ 08:30 đến 17:00",
                "06.11.2026-07.11.2026", "2026-11-06 09:00"}) {
            assertFalse(PhoneNumberDetector.containsVietnamesePhoneNumber(text), text);
        }
        for (String text : new String[]{"84.000.000.000", "Owner mobile 0905 123 456",
                "Call the owner on 0901 234 567", "0901234567"}) {
            assertTrue(PhoneNumberDetector.containsVietnamesePhoneNumber(text), text);
        }
    }

    /** SV-212 rows R-1 to R-4: a valid date and a clock time in a note are not a phone number (owner 2026-11-14). */
    @Test
    void containsVietnamesePhoneNumber_dateWithTime_isNotAPhone() {
        for (String text : new String[]{"Gặp chủ 06.11.2026 09:00", "Gặp chủ 06.11.2026 09h00",
                "Gặp chủ 06-11-2026 10 giờ", "Gặp chủ 06. 11. 2026 09:00"}) {
            assertFalse(PhoneNumberDetector.containsVietnamesePhoneNumber(text), text);
        }
    }

    /**
     * SV-212 rows R-5 to R-8: a number written right after a floor number, before a duration or after a date is
     * still found, and a date does not hide a number (owner 2026-11-14).
     */
    @Test
    void containsVietnamesePhoneNumber_numberRightAfterAnotherNumber_isDetected() {
        for (String text : new String[]{"Tầng 3 0905 123 456", "0905 123 456 15 phút", "06.11.2026 0905 123 456",
                "Gặp chủ 06.11.2026 09:00, gọi 0905123456"}) {
            assertTrue(PhoneNumberDetector.containsVietnamesePhoneNumber(text), text);
        }
    }

    /** SV-212 rows R-9 and R-10: a colon is an edge, and the clock time mask does not hide a number next to it. */
    @Test
    void containsVietnamesePhoneNumber_numberNextToAColon_isDetected() {
        for (String text : new String[]{"SĐT1:0905123456", "0905123456:15"}) {
            assertTrue(PhoneNumberDetector.containsVietnamesePhoneNumber(text), text);
        }
    }

    /**
     * What the early "no" rests on, for every code point: the form the patterns read holds no more digits than the count
     * says, and no digit joins with a mark, so the digits of a text are those of its characters.
     */
    @Test
    void digits_noCharacterGivesMoreThanCounted() {
        for (int point = 0; point <= Character.MAX_CODE_POINT; point++) {
            String one = Character.toString(point);
            long digits = digits(Normalizer.normalize(one, Normalizer.Form.NFKC));
            String name = Integer.toHexString(point);

            assertEquals(digits, digits(Normalizer.normalize(one, Normalizer.Form.NFKD)), name);
            assertTrue(digits <= PhoneNumberDetector.mostDigits(point), name);
            if (digits(Normalizer.normalize(one, Normalizer.Form.NFD)) > 0) {
                assertTrue(point >= '0' && point <= '9', name);
            }
        }
    }

    /** The patterns alone, without the early "no", give the same answer for every text. */
    @Test
    void containsVietnamesePhoneNumber_answersAsThePatternsAlone() {
        Random random = new Random(444);
        String[] pieces = {"0", "9", "84", "+", " ", ".", "-", "(", ")", ":", "\u00A0", "\u2013", "\u200B", "\uFF10",
                "\uFF19", "\u2460", "\u2469", "\u2152", "\u33FE", "\u3358", "\u2079", "\uFDFA", "\u0301", "\u0660",
                "a", "\uD83D\uDE00", "\uD835\uDFCE", "\uD800", "06.11.2026", "09:00", "0905", "123"};
        int found = 0;
        for (int round = 0; round < 300_000; round++) {
            StringBuilder built = new StringBuilder();
            int kinds = 1 + random.nextInt(4);
            int[] kind = random.ints(kinds, 0, pieces.length).toArray();
            for (int i = random.nextInt(20); i >= 0; i--) {
                built.append(pieces[random.nextInt(3) == 0 ? random.nextInt(10) : kind[random.nextInt(kinds)]]);
            }
            String text = built.toString();
            boolean expected = patternsAlone(text);
            found += expected ? 1 : 0;

            assertEquals(expected, PhoneNumberDetector.containsVietnamesePhoneNumber(text),
                    () -> text.codePoints().mapToObj(Integer::toHexString).toList().toString());
        }
        assertTrue(found > 3_000 && found < 297_000, "found " + found);
    }

    /** Many texts without a digit; the limit is generous for a slow machine. */
    @Test
    void containsVietnamesePhoneNumber_manyTextsWithoutDigits_areReadInTime() {
        String text = "\uFDFA".repeat(2_000);

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            for (int i = 0; i < 10_000; i++) {
                assertFalse(PhoneNumberDetector.containsVietnamesePhoneNumber(text));
            }
        });
    }

    private static long digits(String text) {
        return text.chars().filter(c -> c >= '0' && c <= '9').count();
    }

    /** The patterns of the detector as they stood before the early "no" (SV-212). */
    private static boolean patternsAlone(String text) {
        String compatible = Normalizer.normalize(text, Normalizer.Form.NFKC).replaceAll("\\p{Cf}", "");
        String masked = compatible.replaceAll("(?<!\\d)(?:0?[1-9]|[12]\\d|3[01])([.\\p{Pd}\\u2212])(?:0?[1-9]|1[0-2])\\1"
                + "(?:19|20)\\d{2}(?!\\d)", "_").replaceAll("(?<![\\d:])(?:[01]?\\d|2[0-3]):[0-5]\\d(?![\\d:])", "_");
        return PHONE.matcher(masked).find();
    }

    private static final Pattern PHONE = Pattern.compile(
            "(?<!\\d)(?<!\\d[\\p{Pd}\\u2212.])(?:\\+[\\s\\p{Z}\\p{Pd}\\u2212.()]*)?"
                    + "(?:8[\\s\\p{Z}\\p{Pd}\\u2212.()]*4|0)(?:[\\s\\p{Z}\\p{Pd}\\u2212.()]*\\d){9,10}"
                    + "(?!\\d)(?![\\p{Pd}\\u2212.]\\d)");
}
