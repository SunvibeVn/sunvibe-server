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
        assertThrows(IllegalArgumentException.class, () -> new DraftPhotos(-1, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new DraftPhotos(1, null));
        assertThrows(IllegalArgumentException.class, () -> new DraftPhotos(2, Arrays.asList("Bếp", null)));
        assertThrows(IllegalArgumentException.class, () -> new DraftPhotos(1, List.of("Bếp", "Ban công")));
    }

    @Test
    void none_zeroAndEmpty() {
        assertEquals(0, DraftPhotos.NONE.liveCount());
        assertEquals(List.of(), DraftPhotos.NONE.receivedCaptions());
    }

    @Test
    void receivedCaptions_copied() {
        List<String> captions = new ArrayList<>(List.of("Bếp"));
        DraftPhotos photos = new DraftPhotos(3, captions);
        captions.add("Ban công");

        assertEquals(List.of("Bếp"), photos.receivedCaptions());
        assertThrows(UnsupportedOperationException.class, () -> photos.receivedCaptions().add("Phòng tắm"));
    }
}
