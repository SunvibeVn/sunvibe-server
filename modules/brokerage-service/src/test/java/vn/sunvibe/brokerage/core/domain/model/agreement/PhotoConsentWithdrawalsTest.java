package vn.sunvibe.brokerage.core.domain.model.agreement;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The withdrawal dates an agreement keeps per photo item (brokerage-agreement BR-9 "Phạm vi áp", BR-17; E05-S9a spec
 * S9a-D5, WD-2): the later date per item, an item off from a withdrawal on or after the signing of the version that
 * counts or when that date is unknown, and no date in a text.
 */
class PhotoConsentWithdrawalsTest {

    private static final LocalDate D0 = LocalDate.parse("2026-11-20");
    private static final LocalDate D1 = LocalDate.parse("2026-12-01");
    private static final LocalDate D2 = LocalDate.parse("2026-12-05");

    @Test
    void with_laterDatePerItem_bothSetsBoth() {
        assertNull(PhotoConsentWithdrawals.NONE.interiorReportedOnOrNull());
        assertNull(PhotoConsentWithdrawals.NONE.exteriorReportedOnOrNull());

        PhotoConsentWithdrawals exterior = PhotoConsentWithdrawals.NONE.with(PhotoConsentWithdrawalType.EXTERIOR, D2);
        assertEquals(new PhotoConsentWithdrawals(null, D2), exterior);

        PhotoConsentWithdrawals both = exterior.with(PhotoConsentWithdrawalType.BOTH, D1);
        assertEquals(new PhotoConsentWithdrawals(D1, D2), both);

        assertEquals(new PhotoConsentWithdrawals(D1, D2), both.with(PhotoConsentWithdrawalType.INTERIOR, D0));
        assertEquals(new PhotoConsentWithdrawals(D2, D2), both.with(PhotoConsentWithdrawalType.INTERIOR, D2));
    }

    @Test
    void offFor_signedDateEdges_offOnOrAfterAndWhenUnknown() {
        PhotoConsentWithdrawals interior = PhotoConsentWithdrawals.NONE.with(PhotoConsentWithdrawalType.INTERIOR, D1);

        assertTrue(interior.interiorOffFor(D1));
        assertTrue(interior.interiorOffFor(D1.minusDays(1)));
        assertFalse(interior.interiorOffFor(D1.plusDays(1)));
        assertTrue(interior.interiorOffFor(null));

        assertFalse(interior.exteriorOffFor(D1));
        assertFalse(interior.exteriorOffFor(D1.minusDays(1)));
        assertFalse(interior.exteriorOffFor(null));

        PhotoConsentWithdrawals exterior = PhotoConsentWithdrawals.NONE.with(PhotoConsentWithdrawalType.EXTERIOR, D1);
        assertTrue(exterior.exteriorOffFor(D1));
        assertFalse(exterior.exteriorOffFor(D1.plusDays(1)));
        assertTrue(exterior.exteriorOffFor(null));
        assertFalse(exterior.interiorOffFor(null));

        assertFalse(PhotoConsentWithdrawals.NONE.interiorOffFor(D1));
        assertFalse(PhotoConsentWithdrawals.NONE.interiorOffFor(null));
        assertFalse(PhotoConsentWithdrawals.NONE.exteriorOffFor(D1));
        assertFalse(PhotoConsentWithdrawals.NONE.exteriorOffFor(null));
    }

    @Test
    void toString_namesNoDate() {
        String text = PhotoConsentWithdrawals.NONE.with(PhotoConsentWithdrawalType.INTERIOR, D1).toString();

        assertEquals("PhotoConsentWithdrawals[interior=true, exterior=false]", text);
        assertFalse(text.contains(D1.toString()));
    }
}
