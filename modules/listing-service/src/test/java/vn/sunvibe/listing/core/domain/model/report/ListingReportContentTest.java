package vn.sunvibe.listing.core.domain.model.report;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.domain.exception.ListingReportValueException;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * What a reporter sends, checked before any listing is read (listing-detail E07-S2 spec E07S2-D8 to D10): the
 * description stripped and bounded in UTF-16 units, the contact parsed, and the consent required with a contact and
 * dropped without one. Each refusal names one field.
 */
class ListingReportContentTest {

    private static final Instant NOW = Instant.parse("2026-12-09T03:00:00Z");
    private static final String CURRENT = "listing-report-2026-11-14";
    private static final String SMILE = new String(Character.toChars(0x1F600));

    @Test
    void of_description_strippedBlankAbsent() {
        assertEquals("abc", of(ListingReportCategory.WRONG_INFORMATION, "  abc  ").descriptionOrNull());
        assertNull(of(ListingReportCategory.WRONG_INFORMATION, "   ").descriptionOrNull());
        assertNull(of(ListingReportCategory.WRONG_INFORMATION, null).descriptionOrNull());
    }

    @Test
    void of_descriptionLengths_thousandTakenThousandOneRefused() {
        String thousand = "a".repeat(1000);

        assertEquals(thousand, of(ListingReportCategory.SUSPECTED_SCAM, thousand).descriptionOrNull());
        assertRefused("description", () -> of(ListingReportCategory.SUSPECTED_SCAM, "a".repeat(1001)));
    }

    @Test
    void of_otherDescription_twentyTakenNineteenRefused() {
        String twenty = SMILE + "a".repeat(18);
        String nineteen = SMILE + "a".repeat(17);

        assertEquals(20, twenty.length());
        assertEquals(twenty, of(ListingReportCategory.OTHER, twenty).descriptionOrNull());
        assertRefused("description", () -> of(ListingReportCategory.OTHER, nineteen));
        assertRefused("description", () -> of(ListingReportCategory.OTHER, null));
    }

    @Test
    void of_descriptionNul_refused() {
        assertRefused("description", () -> of(ListingReportCategory.WRONG_INFORMATION, "abc\u0000def"));
    }

    @Test
    void of_contactWithoutConsent_refusedOnConsent() {
        assertRefused("consent", () -> ListingReportContent.of(ListingReportCategory.ALREADY_RENTED, null,
                "0905123456", null, CURRENT, NOW));
        assertRefused("consent", () -> ListingReportContent.of(ListingReportCategory.ALREADY_RENTED, null,
                "0905123456", false, CURRENT, NOW));
    }

    @Test
    void of_contactWithConsent_consentBuiltAtNow() {
        ListingReportContent content = ListingReportContent.of(ListingReportCategory.MONEY_REQUESTED, null,
                " 0905 123 456 ", true, CURRENT, NOW);

        assertEquals(new ReporterContact(ReporterContactType.PHONE, "+84905123456"), content.contactOrNull());
        assertEquals(new ListingReportConsent("listing-report-2026-11-14", "LISTING_REPORT_CONTACT", NOW),
                content.consentOrNull());
    }

    @Test
    void of_noContact_consentDropped() {
        ListingReportContent content = ListingReportContent.of(ListingReportCategory.PRIVACY_EXPOSURE, null, "   ",
                true, CURRENT, NOW);

        assertNull(content.contactOrNull());
        assertNull(content.consentOrNull());
    }

    @Test
    void of_wrongNoticeVersion_refusedOnNoticeVersion() {
        assertRefused("consent.noticeVersion", () -> ListingReportContent.of(ListingReportCategory.WRONG_INFORMATION,
                null, "a@b.vn", true, "listing-report-2026-01-01", NOW));
    }

    @Test
    void of_badContact_refusedOnContactBeforeConsent() {
        assertRefused("contact", () -> ListingReportContent.of(ListingReportCategory.WRONG_INFORMATION, null, "abc",
                null, null, NOW));
    }

    private static ListingReportContent of(ListingReportCategory category, String description) {
        return ListingReportContent.of(category, description, null, null, null, NOW);
    }

    private static void assertRefused(String field, Runnable call) {
        ListingReportValueException refused = assertThrows(ListingReportValueException.class, call::run);

        assertEquals(field, refused.field());
    }
}
