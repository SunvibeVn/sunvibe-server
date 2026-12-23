package vn.sunvibe.listing.core.domain.model.listing;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The note of a pause, an urgent unpublish and a reinstatement (listing-publish E06-S8 spec E06S8-D3, ST-16; plan
 * E06S8-P2): the rule of {@link ReviewNote}, and required, so nothing that normalizes to none is a note; never shown by
 * its text.
 */
class StopNoteTest {

    private static final String SMILE = new String(Character.toChars(0x1F600));

    @Test
    void of_normalizedAndBounded_keptOrRefused() {
        assertEquals("a\nb", StopNote.of("  a\r\nb ").text());
        assertThrows(IllegalArgumentException.class, () -> StopNote.of(null));
        assertThrows(IllegalArgumentException.class, () -> StopNote.of(""));
        assertThrows(IllegalArgumentException.class, () -> StopNote.of(" \r\n\t "));
        assertThrows(IllegalArgumentException.class, () -> StopNote.of("\u00A0\u3000"));
        assertEquals(SMILE.repeat(1000), StopNote.of(SMILE.repeat(1000)).text());
        assertThrows(IllegalArgumentException.class, () -> StopNote.of(SMILE.repeat(1001)));
        assertThrows(IllegalArgumentException.class, () -> StopNote.of("Ghi chú \u0007 sai"));
        assertThrows(IllegalArgumentException.class, () -> StopNote.of("Ghi\u200Bchú"));
        assertThrows(IllegalArgumentException.class, () -> new StopNote(" untrimmed"));
        assertThrows(IllegalArgumentException.class, () -> new StopNote(null));
    }

    @Test
    void toString_namesNoText() {
        StopNote note = StopNote.of("Chủ nhà gọi báo khẩn");

        assertEquals("StopNote[hidden]", note.toString());
        assertFalse(note.toString().contains("khẩn"));
    }
}
