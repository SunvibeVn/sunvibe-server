package vn.sunvibe.listing.core.domain.model.listing;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

    @Test
    void new_negativeRowVersion_refused() {
        assertThrows(IllegalArgumentException.class, () -> new PublicFingerprint(true, -1));
    }
}
