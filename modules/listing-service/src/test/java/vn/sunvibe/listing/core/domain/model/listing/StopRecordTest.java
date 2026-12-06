package vn.sunvibe.listing.core.domain.model.listing;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pause and takedown records (listing-publish E06-S8 spec E06S8-D4; plan E06S8-P2, P9): the rules their tables'
 * CHECKs hold, opened and closed once each, and never showing a note through their text.
 */
class StopRecordTest {

    private static final Instant AT = Instant.parse("2026-11-29T03:00:00.123456Z");
    private static final String SECRET = "Chủ nhà xin hoãn vì sửa bếp";

    @Test
    void pauseRecord_openAndResumed_rules() {
        PauseRecord opened = PauseRecord.opened("P1", "L1", PauseReasonGroup.OWNER_DEFERRAL, StopNote.of(SECRET), "S1",
                AT);

        assertTrue(opened.open());
        assertNull(opened.resumedByOrNull());
        assertNull(opened.resumedAtOrNull());
        PauseRecord resumed = opened.resumed("M1", AT.plusSeconds(60));
        assertFalse(resumed.open());
        assertEquals("M1", resumed.resumedByOrNull());
        assertEquals(AT.plusSeconds(60), resumed.resumedAtOrNull());
        assertEquals(opened.id(), resumed.id());
        assertEquals(opened.note(), resumed.note());
        assertThrows(IllegalStateException.class, () -> resumed.resumed("M2", AT.plusSeconds(120)));
        assertThrows(IllegalArgumentException.class, () -> new PauseRecord("P1", "L1", PauseReasonGroup.OTHER,
                StopNote.of(SECRET), "S1", AT, "M1", AT.minusSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new PauseRecord("P1", "L1", PauseReasonGroup.OTHER,
                StopNote.of(SECRET), "S1", AT, "M1", null));
        assertThrows(IllegalArgumentException.class, () -> new PauseRecord("P1", "L1", PauseReasonGroup.OTHER,
                StopNote.of(SECRET), "S1", AT, null, AT));
        assertThrows(IllegalArgumentException.class, () -> PauseRecord.opened("P1", "L1", null, StopNote.of(SECRET),
                "S1", AT));
        assertThrows(IllegalArgumentException.class, () -> PauseRecord.opened("P1", "L1", PauseReasonGroup.OTHER, null,
                "S1", AT));
        assertFalse(opened.toString().contains("hoãn"));
        assertFalse(resumed.toString().contains("hoãn"));
    }

    @Test
    void takedownRecord_stateBeforeAndReinstated_rules() {
        for (ListingState state : List.of(ListingState.UNPUBLISHED, ListingState.PUBLISHED, ListingState.PAUSED)) {
            TakedownRecord opened = TakedownRecord.opened("T1", "L1", TakedownReasonGroup.COMPLAINT, StopNote.of(SECRET),
                    "R1", AT, state);
            assertTrue(opened.open(), state.name());
            assertEquals(state, opened.stateBefore());
        }
        for (ListingState state : List.of(ListingState.URGENTLY_UNPUBLISHED, ListingState.ARCHIVED)) {
            assertThrows(IllegalArgumentException.class, () -> TakedownRecord.opened("T1", "L1",
                    TakedownReasonGroup.COMPLAINT, StopNote.of(SECRET), "R1", AT, state), state.name());
        }
        TakedownRecord opened = TakedownRecord.opened("T1", "L1", TakedownReasonGroup.SUSPECTED_FRAUD,
                StopNote.of(SECRET), "R1", AT, ListingState.PUBLISHED);
        TakedownRecord reinstated = opened.reinstated("R2", AT.plusSeconds(60), StopNote.of("Đã xác minh"));

        assertFalse(reinstated.open());
        assertEquals("R2", reinstated.reinstatedByOrNull());
        assertEquals(AT.plusSeconds(60), reinstated.reinstatedAtOrNull());
        assertEquals("Đã xác minh", reinstated.reinstatementNoteOrNull().text());
        assertEquals(ListingState.PUBLISHED, reinstated.stateBefore());
        assertThrows(IllegalStateException.class, () -> reinstated.reinstated("R3", AT.plusSeconds(120),
                StopNote.of("Lần hai")));
        assertThrows(IllegalArgumentException.class, () -> new TakedownRecord("T1", "L1",
                TakedownReasonGroup.COMPLAINT, StopNote.of(SECRET), "R1", AT, ListingState.PUBLISHED, "R2",
                AT.plusSeconds(1), null));
        assertThrows(IllegalArgumentException.class, () -> new TakedownRecord("T1", "L1",
                TakedownReasonGroup.COMPLAINT, StopNote.of(SECRET), "R1", AT, ListingState.PUBLISHED, null, null,
                StopNote.of("Ghi chú")));
        assertThrows(IllegalArgumentException.class, () -> new TakedownRecord("T1", "L1",
                TakedownReasonGroup.COMPLAINT, StopNote.of(SECRET), "R1", AT, ListingState.PUBLISHED, "R2",
                AT.minusSeconds(1), StopNote.of("Ghi chú")));
        assertFalse(reinstated.toString().contains("hoãn"));
        assertFalse(reinstated.toString().contains("xác minh"));
    }
}
