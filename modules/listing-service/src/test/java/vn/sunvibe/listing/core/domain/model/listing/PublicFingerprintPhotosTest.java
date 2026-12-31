package vn.sunvibe.listing.core.domain.model.listing;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The photo labels of the public fingerprint (listing-publish E06-S14 spec 5.6, N-3): each one alone is a change. */
class PublicFingerprintPhotosTest {

    private static final LocalDate DATE = LocalDate.of(2026, 11, 25);

    @Test
    void differsFrom_eachPhotoFlag_true() {
        PublicFingerprint both = new PublicFingerprint(true, 3, DATE, true, true);

        assertAll(
                () -> assertTrue(both.differsFrom(new PublicFingerprint(true, 3, DATE, false, true)), "the interior"),
                () -> assertTrue(both.differsFrom(new PublicFingerprint(true, 3, DATE, true, false)), "the exterior"),
                () -> assertFalse(both.differsFrom(new PublicFingerprint(true, 3, DATE, true, true)), "the same"));
    }

    @Test
    void shortConstructors_noPhotos() {
        assertAll(
                () -> assertEquals(new PublicFingerprint(true, 3, null, false, false), new PublicFingerprint(true, 3)),
                () -> assertEquals(new PublicFingerprint(true, 3, DATE, false, false),
                        new PublicFingerprint(true, 3, DATE)));
    }
}
