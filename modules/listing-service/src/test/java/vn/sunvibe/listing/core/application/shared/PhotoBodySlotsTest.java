package vn.sunvibe.listing.core.application.shared;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The photo bodies one instance takes at a time (listing-publish E06-S11 spec 5.6): never waits, freed by release. */
class PhotoBodySlotsTest {

    @Test
    void tryAcquire_allTaken_falseUntilReleased() {
        PhotoBodySlots slots = new PhotoBodySlots(new ListingPhotoSettings(false, true,
                ListingPhotoSettings.StoreKind.NONE, null, null,
                new ListingPhotoSettings.S3(null, "auto", null, null, null, null), 2));

        assertTrue(slots.tryAcquire());
        assertTrue(slots.tryAcquire());
        assertFalse(slots.tryAcquire());

        slots.release();
        assertTrue(slots.tryAcquire());
        assertFalse(slots.tryAcquire());
    }
}
