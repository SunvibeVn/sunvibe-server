package vn.sunvibe.listing.core.domain.model.photo;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The order of a revision's photos and its cover as one value (listing-publish US-3 AC-4; E06-S13 spec 5.1). */
class PhotoArrangementTest {

    @Test
    void create_repeatedIdOrCoverOutside_refused() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new PhotoArrangement(List.of("P1", "P2", "P1"), null)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new PhotoArrangement(List.of("P1", "P2"), "P3")),
                () -> assertThrows(IllegalArgumentException.class, () -> new PhotoArrangement(List.of(), "P1")),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new PhotoArrangement(Arrays.asList("P1", null), null)),
                () -> assertThrows(IllegalArgumentException.class, () -> new PhotoArrangement(null, null)));
    }

    @Test
    void create_noCoverOrNoPhoto_accepted() {
        assertEquals(List.of("P2", "P1"), new PhotoArrangement(List.of("P2", "P1"), null).photoIds());
        assertNull(new PhotoArrangement(List.of("P2", "P1"), null).coverPhotoIdOrNull());
        assertEquals("P1", new PhotoArrangement(List.of("P2", "P1"), "P1").coverPhotoIdOrNull());
        assertEquals(List.of(), new PhotoArrangement(List.of(), null).photoIds());
    }

    /** What the caller does to its list afterwards changes nothing, and two orders of the same photos are not equal. */
    @Test
    void create_copiesTheList_orderCounts() {
        List<String> ids = new ArrayList<>(List.of("P1", "P2"));
        PhotoArrangement arrangement = new PhotoArrangement(ids, "P2");
        ids.add("P3");

        assertEquals(List.of("P1", "P2"), arrangement.photoIds());
        assertEquals(new PhotoArrangement(List.of("P1", "P2"), "P2"), arrangement);
        assertNotEquals(new PhotoArrangement(List.of("P2", "P1"), "P2"), arrangement);
    }
}
