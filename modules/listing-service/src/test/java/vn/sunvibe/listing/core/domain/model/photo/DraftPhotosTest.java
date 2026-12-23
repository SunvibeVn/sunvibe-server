package vn.sunvibe.listing.core.domain.model.photo;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** What a submission needs of a revision's photos (listing-publish E06-S11 spec 5.1). */
class DraftPhotosTest {

    @Test
    void new_brokenInvariant_refused() {
        assertThrows(IllegalArgumentException.class, () -> new DraftPhotos(-1, 0, false, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new DraftPhotos(1, 0, false, null));
        assertThrows(IllegalArgumentException.class,
                () -> new DraftPhotos(2, 0, false, Arrays.asList("Bếp", null)));
        assertThrows(IllegalArgumentException.class,
                () -> new DraftPhotos(1, 0, false, List.of("Bếp", "Ban công")));
    }

    /** E06-S13 spec 5.1: a photo that is not READY is one of the live ones. */
    @Test
    void create_notReadyAboveLive_refused() {
        assertThrows(IllegalArgumentException.class, () -> new DraftPhotos(1, 2, false, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new DraftPhotos(1, -1, false, List.of()));

        assertEquals(2, new DraftPhotos(2, 2, true, List.of()).notReadyCount());
    }

    /** E06-S13 spec 5.1: the cover is one of the live photos. */
    @Test
    void create_coverWithoutPhoto_refused() {
        assertThrows(IllegalArgumentException.class, () -> new DraftPhotos(0, 0, true, List.of()));
    }

    @Test
    void none_zeroAndEmpty() {
        assertEquals(0, DraftPhotos.NONE.liveCount());
        assertEquals(List.of(), DraftPhotos.NONE.receivedCaptions());
    }

    @Test
    void receivedCaptions_copied() {
        List<String> captions = new ArrayList<>(List.of("Bếp"));
        DraftPhotos photos = new DraftPhotos(3, 0, false, captions);
        captions.add("Ban công");

        assertEquals(List.of("Bếp"), photos.receivedCaptions());
        assertThrows(UnsupportedOperationException.class, () -> photos.receivedCaptions().add("Phòng tắm"));
    }
}
