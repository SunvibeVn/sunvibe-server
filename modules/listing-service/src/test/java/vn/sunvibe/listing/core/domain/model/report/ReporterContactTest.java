package vn.sunvibe.listing.core.domain.model.report;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import vn.sunvibe.listing.core.domain.exception.ListingReportValueException;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The reporter's contact (listing-detail E07-S2 spec E07S2-D8, D3): a value with {@code @} is an e-mail kept as typed,
 * any other value a Vietnamese phone kept as {@code +84} and 9 digits, by acquisition's phone rule; a refusal names the
 * field {@code contact} only, and the text of a contact never shows its value.
 */
class ReporterContactTest {

    @ParameterizedTest
    @ValueSource(strings = {"0905 123 456", "0905.123.456", "(0905)-123-456", "0905\t123\n456", "+84905123456",
            "+84 905 123 456"})
    void parse_phoneForms_storedPlus84(String raw) {
        ReporterContact contact = ReporterContact.parse(raw);

        assertEquals(ReporterContactType.PHONE, contact.type());
        assertEquals("+84905123456", contact.value());
    }

    @Test
    void parse_eightyFourWithoutPlus_refused() {
        ListingReportValueException refused = assertThrows(ListingReportValueException.class,
                () -> ReporterContact.parse("84905123456"));

        assertEquals("contact", refused.field());
    }

    @Test
    void parse_emailForms_storedAsGiven() {
        String longest = "x".repeat(60) + "@" + "y".repeat(190) + ".vn";

        for (String raw : new String[] {"a@b.vn", "ten.ho+x@mail.example.com", longest}) {
            ReporterContact contact = ReporterContact.parse(raw);

            assertEquals(ReporterContactType.EMAIL, contact.type());
            assertEquals(raw, contact.value());
        }
        assertEquals(254, longest.length());
    }

    static Stream<String> badValues() {
        return Stream.of(
                "090512345",
                "0005123456",
                "abc",
                "a@b",
                "a@@b.vn",
                "@b.vn",
                "a b@c.vn",
                "a@b..vn",
                "a\u0000@b.vn",
                "x".repeat(65) + "@b.vn",
                "x".repeat(60) + "@" + "y".repeat(191) + ".vn");
    }

    @ParameterizedTest
    @MethodSource("badValues")
    void parse_badValues_refusedOnContact(String raw) {
        ListingReportValueException refused = assertThrows(ListingReportValueException.class,
                () -> ReporterContact.parse(raw));

        assertEquals("contact", refused.field());
        assertFalse(refused.getMessage().contains(raw));
    }

    @Test
    void parse_emailOfTwoHundredFiftyFiveUnits_refused() {
        String raw = "x".repeat(60) + "@" + "y".repeat(191) + ".vn";

        assertEquals(255, raw.length());
        assertThrows(ListingReportValueException.class, () -> ReporterContact.parse(raw));
    }

    @Test
    void toString_value_hidden() {
        ReporterContact contact = ReporterContact.parse("0905 123 456");

        assertFalse(contact.toString().contains("905123456"));
        assertEquals("ReporterContact[type=PHONE]", contact.toString());
    }
}
