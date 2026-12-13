package vn.sunvibe.brokerage.core.domain.model.agreement;

import org.junit.jupiter.api.Test;
import vn.sunvibe.brokerage.core.domain.exception.AgreementContentException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The record of an owner's photo permission withdrawal (brokerage-agreement US-7 AC-1, BR-9, BR-17; E05-S9a spec S9a-D3,
 * WD-1): its fields checked in the spec's order, each refusal on its field, the source trimmed under the character rule,
 * and no private value in a text.
 */
class PhotoConsentWithdrawalTest {

    private static final Instant NOW = Instant.parse("2026-12-13T16:30:00Z");
    private static final LocalDate TODAY = AgreementVersion.todayInVietnam(NOW);
    private static final LocalDate REPORTED = LocalDate.parse("2026-12-10");
    private static final String SOURCE = "Owner called the Sale.";
    private static final String STAFF = "01JSTAFF000000000000000000";

    @Test
    void of_missingOrInvalidValues_refusedInOrderOnTheirFields() {
        Map<String, Supplier<PhotoConsentWithdrawal>> cases = new LinkedHashMap<>();
        cases.put("type null", () -> of(null, REPORTED, WithdrawalChannel.PHONE_CALL, SOURCE));
        cases.put("reportedOn null", () -> of(PhotoConsentWithdrawalType.INTERIOR, null, WithdrawalChannel.EMAIL,
                SOURCE));
        cases.put("reportedOn before 2000", () -> of(PhotoConsentWithdrawalType.INTERIOR, LocalDate.parse("1999-12-31"),
                WithdrawalChannel.EMAIL, SOURCE));
        cases.put("reportedOn tomorrow", () -> of(PhotoConsentWithdrawalType.EXTERIOR, TODAY.plusDays(1),
                WithdrawalChannel.EMAIL, SOURCE));
        cases.put("channel null", () -> of(PhotoConsentWithdrawalType.BOTH, REPORTED, null, SOURCE));
        cases.put("source null", () -> of(PhotoConsentWithdrawalType.BOTH, REPORTED, WithdrawalChannel.OTHER, null));
        cases.put("source blank", () -> of(PhotoConsentWithdrawalType.BOTH, REPORTED, WithdrawalChannel.OTHER, "   "));
        cases.put("source 501 units", () -> of(PhotoConsentWithdrawalType.BOTH, REPORTED, WithdrawalChannel.OTHER,
                "a".repeat(501)));
        cases.put("source NUL", () -> of(PhotoConsentWithdrawalType.BOTH, REPORTED, WithdrawalChannel.OTHER,
                "Owner\u0000called"));
        cases.put("source bidi", () -> of(PhotoConsentWithdrawalType.BOTH, REPORTED, WithdrawalChannel.OTHER,
                "Owner‮called"));
        cases.put("type before source", () -> of(null, REPORTED, WithdrawalChannel.OTHER, "   "));
        cases.put("reportedOn before channel", () -> of(PhotoConsentWithdrawalType.INTERIOR, TODAY.plusDays(1), null,
                SOURCE));
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("type null", "type");
        expected.put("reportedOn null", "reportedOn");
        expected.put("reportedOn before 2000", "reportedOn");
        expected.put("reportedOn tomorrow", "reportedOn");
        expected.put("channel null", "channel");
        expected.put("source null", "source");
        expected.put("source blank", "source");
        expected.put("source 501 units", "source");
        expected.put("source NUL", "source");
        expected.put("source bidi", "source");
        expected.put("type before source", "type");
        expected.put("reportedOn before channel", "reportedOn");

        Map<String, String> actual = new LinkedHashMap<>();
        cases.forEach((name, call) -> actual.put(name,
                assertThrows(AgreementContentException.class, call::get, name).field()));
        assertEquals(expected, actual);
    }

    @Test
    void of_todayInVietnamAndPaddedSource_acceptedStripped() {
        assertEquals(LocalDate.parse("2026-12-13"), TODAY);

        PhotoConsentWithdrawal today = of(PhotoConsentWithdrawalType.INTERIOR, TODAY, WithdrawalChannel.PHONE_CALL,
                "  " + SOURCE + "  ");
        assertEquals(new PhotoConsentWithdrawal(PhotoConsentWithdrawalType.INTERIOR, TODAY,
                WithdrawalChannel.PHONE_CALL, SOURCE, STAFF, NOW), today);

        String withEmoji = "😀" + "a".repeat(498);
        assertEquals(500, withEmoji.length());
        assertEquals(withEmoji, of(PhotoConsentWithdrawalType.BOTH, AgreementPeriod.EARLIEST,
                WithdrawalChannel.MESSAGE, withEmoji).source());
    }

    @Test
    void toString_namesTheTypeOnly() {
        String text = of(PhotoConsentWithdrawalType.INTERIOR, REPORTED, WithdrawalChannel.PHONE_CALL, SOURCE).toString();

        assertEquals("PhotoConsentWithdrawal[INTERIOR]", text);
        assertFalse(text.contains(REPORTED.toString()));
        assertFalse(text.contains("PHONE_CALL"));
        assertFalse(text.contains(SOURCE));
    }

    private static PhotoConsentWithdrawal of(PhotoConsentWithdrawalType type, LocalDate reportedOn,
                                             WithdrawalChannel channel, String source) {
        return PhotoConsentWithdrawal.of(type, reportedOn, channel, source, TODAY, STAFF, NOW);
    }
}
