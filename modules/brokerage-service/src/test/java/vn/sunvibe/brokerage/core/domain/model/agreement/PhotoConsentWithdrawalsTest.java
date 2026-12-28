package vn.sunvibe.brokerage.core.domain.model.agreement;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The latest reported date of each photo item (brokerage-agreement BR-9, BR-12, BR-17; E05-S9b spec S9b-D3, WD-2): a
 * record keeps the later date of each item it covers, and an item is off for a signed agreement dated on or before it.
 */
class PhotoConsentWithdrawalsTest {

    private static final LocalDate EARLY = LocalDate.parse("2027-01-05");
    private static final LocalDate SIGNED = LocalDate.parse("2027-01-10");
    private static final LocalDate LATE = LocalDate.parse("2027-02-01");

    @Test
    void with_laterOrEarlierDate_keepsTheLaterPerItem() {
        PhotoConsentWithdrawals interior = PhotoConsentWithdrawals.NONE.with(PhotoConsentWithdrawalType.INTERIOR, SIGNED);

        assertEquals(new PhotoConsentWithdrawals(SIGNED, null), interior);
        assertEquals(new PhotoConsentWithdrawals(LATE, null), interior.with(PhotoConsentWithdrawalType.INTERIOR, LATE));
        assertEquals(interior, interior.with(PhotoConsentWithdrawalType.INTERIOR, EARLY));
        assertEquals(new PhotoConsentWithdrawals(SIGNED, EARLY),
                interior.with(PhotoConsentWithdrawalType.EXTERIOR, EARLY));
        assertEquals(new PhotoConsentWithdrawals(SIGNED, LATE), interior.with(PhotoConsentWithdrawalType.EXTERIOR, EARLY)
                .with(PhotoConsentWithdrawalType.EXTERIOR, LATE));
    }

    @Test
    void with_both_setsBothItems() {
        assertEquals(new PhotoConsentWithdrawals(SIGNED, SIGNED),
                PhotoConsentWithdrawals.NONE.with(PhotoConsentWithdrawalType.BOTH, SIGNED));
        assertEquals(new PhotoConsentWithdrawals(LATE, SIGNED),
                new PhotoConsentWithdrawals(LATE, EARLY).with(PhotoConsentWithdrawalType.BOTH, SIGNED));
    }

    @Test
    void offFor_dateAgainstTheSignedDate_eachItem() {
        assertOff(new PhotoConsentWithdrawals(LATE, EARLY), true, false);
        assertOff(new PhotoConsentWithdrawals(EARLY, LATE), false, true);
        // a record of the very day the agreement was signed counts
        assertOff(new PhotoConsentWithdrawals(SIGNED, EARLY), true, false);
        assertOff(new PhotoConsentWithdrawals(EARLY, SIGNED), false, true);
        assertOff(new PhotoConsentWithdrawals(LATE, null), true, false);
        assertOff(new PhotoConsentWithdrawals(null, LATE), false, true);
        assertOff(PhotoConsentWithdrawals.NONE, false, false);

        PhotoConsentWithdrawals interiorOnly = new PhotoConsentWithdrawals(EARLY, null);
        assertTrue(interiorOnly.interiorOffFor(null));
        assertFalse(interiorOnly.exteriorOffFor(null));
        PhotoConsentWithdrawals exteriorOnly = new PhotoConsentWithdrawals(null, EARLY);
        assertFalse(exteriorOnly.interiorOffFor(null));
        assertTrue(exteriorOnly.exteriorOffFor(null));
    }

    /** brokerage-agreement BR-17: the reported dates stay out of every log line. */
    @Test
    void toString_holdsNoDate() {
        assertEquals("PhotoConsentWithdrawals[hidden]", new PhotoConsentWithdrawals(EARLY, LATE).toString());
    }

    private static void assertOff(PhotoConsentWithdrawals withdrawals, boolean interiorOff, boolean exteriorOff) {
        assertEquals(interiorOff, withdrawals.interiorOffFor(SIGNED));
        assertEquals(exteriorOff, withdrawals.exteriorOffFor(SIGNED));
    }
}
