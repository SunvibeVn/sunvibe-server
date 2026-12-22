package vn.sunvibe.listing.core.domain.model.photo;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a revision changes in the live revision's photos (listing-publish US-4 AC-2; E06-S13 spec 4.8; S13-AC-10). */
class PhotoDifferenceTest {

    @Test
    void between_addedAndRemoved_eachInItsOwnOrder() {
        PhotoDifference difference = PhotoDifference.between(arrangement("P4", "P4", "P1", "P2", "P3"),
                arrangement("P4", "P9", "P2", "P4", "P8"));

        assertAll(
                () -> assertEquals(List.of("P9", "P8"), difference.added()),
                () -> assertEquals(List.of("P1", "P3"), difference.removed()),
                () -> assertFalse(difference.isEmpty()));
        // either list alone makes a difference
        assertEquals(new PhotoDifference(List.of("P2"), List.of(), false, false),
                PhotoDifference.between(arrangement("P1", "P1"), arrangement("P1", "P1", "P2")));
        assertEquals(new PhotoDifference(List.of(), List.of("P2"), false, false),
                PhotoDifference.between(arrangement("P1", "P1", "P2"), arrangement("P1", "P1")));
        assertFalse(new PhotoDifference(List.of("P2"), List.of(), false, false).isEmpty());
        assertFalse(new PhotoDifference(List.of(), List.of("P2"), false, false).isEmpty());
    }

    @Test
    void between_coverOnOneSideOnly_coverChanged() {
        PhotoDifference changed = new PhotoDifference(List.of(), List.of(), true, false);

        assertAll(
                () -> assertEquals(changed,
                        PhotoDifference.between(arrangement(null, "P1", "P2"), arrangement("P1", "P1", "P2"))),
                () -> assertEquals(changed,
                        PhotoDifference.between(arrangement("P1", "P1", "P2"), arrangement(null, "P1", "P2"))),
                () -> assertEquals(changed,
                        PhotoDifference.between(arrangement("P1", "P1", "P2"), arrangement("P2", "P1", "P2"))),
                () -> assertFalse(changed.isEmpty()));
    }

    /** Only the photos both hold count: P9 came and P3 went beside the two that changed places. */
    @Test
    void between_commonPhotosReordered_orderChanged() {
        PhotoDifference difference = PhotoDifference.between(arrangement("P1", "P1", "P3", "P2"),
                arrangement("P1", "P2", "P9", "P1"));

        assertEquals(new PhotoDifference(List.of("P9"), List.of("P3"), false, true), difference);
        assertFalse(new PhotoDifference(List.of(), List.of(), false, true).isEmpty());
    }

    @Test
    void between_photoAddedInFront_orderNotChanged() {
        assertEquals(new PhotoDifference(List.of("P9"), List.of(), false, false),
                PhotoDifference.between(arrangement("P1", "P1", "P2"), arrangement("P1", "P9", "P1", "P2")));
    }

    @Test
    void between_same_empty() {
        for (String coverOrNull : new String[] {"P2", null}) {
            PhotoDifference difference = PhotoDifference.between(arrangement(coverOrNull, "P1", "P2"),
                    arrangement(coverOrNull, "P1", "P2"));

            assertEquals(new PhotoDifference(List.of(), List.of(), false, false), difference);
            assertTrue(difference.isEmpty());
        }
        assertTrue(PhotoDifference.between(arrangement(null), arrangement(null)).isEmpty());
    }

    private static PhotoArrangement arrangement(String coverOrNull, String... photoIds) {
        return new PhotoArrangement(List.of(photoIds), coverOrNull);
    }
}
