package vn.sunvibe.listing.core.domain.model.listing;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The public fingerprint of the listing job (listing-publish E06-S7c spec E06S7c-D4): whether the listing is visible and
 * its data version; none stored counts as changed.
 */
class PublicFingerprintTest {

    @Test
    void differsFrom_noneOrAnotherComponent_true() {
        PublicFingerprint fingerprint = new PublicFingerprint(true, 3);

        assertAll(
                () -> assertTrue(fingerprint.differsFrom(null), "none stored"),
                () -> assertTrue(fingerprint.differsFrom(new PublicFingerprint(false, 3)), "another visibility"),
                () -> assertTrue(fingerprint.differsFrom(new PublicFingerprint(true, 4)), "another data version"),
                () -> assertFalse(fingerprint.differsFrom(new PublicFingerprint(true, 3)), "the same"));
    }

    /**
     * listing-detail E07-S3 spec E07S3-D10: the KT-1 date is the third component; a date alone differs, a stored null date
     * (the two-argument form, as every row stored before the column) differs from a date, and the same date does not.
     */
    @Test
    void differsFrom_dateOnly_differs() {
        PublicFingerprint fingerprint = new PublicFingerprint(true, 3, LocalDate.of(2026, 11, 25));

        assertAll(
                () -> assertTrue(fingerprint.differsFrom(new PublicFingerprint(true, 3, LocalDate.of(2026, 11, 20))),
                        "another date"),
                () -> assertTrue(fingerprint.differsFrom(new PublicFingerprint(true, 3)), "a stored null date"),
                () -> assertNull(new PublicFingerprint(true, 3).visitedOnOrNull(), "the two-argument form"),
                () -> assertFalse(fingerprint.differsFrom(new PublicFingerprint(true, 3, LocalDate.of(2026, 11, 25))),
                        "the same"));
    }

    @Test
    void new_negativeRowVersion_refused() {
        assertThrows(IllegalArgumentException.class, () -> new PublicFingerprint(true, -1));
    }
}
