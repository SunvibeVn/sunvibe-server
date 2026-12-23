package vn.sunvibe.listing.core.domain.model.listing;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.domain.repository.TakedownEntry;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The values of an archive and of a takedown mark (listing-publish E06-S9 spec E06S9-D3, D4, D10, D11, D16; plan
 * E06S9-P2): the five reason groups, the system's alone; an archive record names a person's group with its actor and the
 * system's without an actor or a note, and leaves one of the four unarchived states; a blank stop note is none; no record
 * names a note in its text.
 */
class ArchiveValuesTest {

    private static final Instant AT = Instant.parse("2026-11-29T08:00:00Z");
    private static final StopNote NOTE = StopNote.of("Ghi chú riêng");

    @Test
    void archiveReasonGroup_codes_bySystemOnlyAgreementEnded() {
        assertEquals(List.of("UNIT_LET", "CREATED_IN_ERROR", "ADVERTISING_ENDED", "OTHER", "AGREEMENT_ENDED"),
                Arrays.stream(ArchiveReasonGroup.values()).map(Enum::name).toList());
        assertAll(
                () -> assertFalse(ArchiveReasonGroup.UNIT_LET.bySystem()),
                () -> assertFalse(ArchiveReasonGroup.CREATED_IN_ERROR.bySystem()),
                () -> assertFalse(ArchiveReasonGroup.ADVERTISING_ENDED.bySystem()),
                () -> assertFalse(ArchiveReasonGroup.OTHER.bySystem()),
                () -> assertTrue(ArchiveReasonGroup.AGREEMENT_ENDED.bySystem()));
    }

    @Test
    void archiveRecord_pairings_personWithActorSystemWithout() {
        assertAll(
                () -> assertDoesNotThrow(() -> new ArchiveRecord("L1", ArchiveReasonGroup.UNIT_LET, NOTE, "U1", AT,
                        ListingState.PUBLISHED)),
                () -> assertDoesNotThrow(() -> ArchiveRecord.byPerson("L1", ArchiveReasonGroup.OTHER, null, "U1", AT,
                        ListingState.UNPUBLISHED)),
                () -> assertDoesNotThrow(() -> ArchiveRecord.bySystem("L1", AT, ListingState.PAUSED)),
                () -> assertThrows(IllegalArgumentException.class, () -> new ArchiveRecord("L1",
                        ArchiveReasonGroup.UNIT_LET, NOTE, null, AT, ListingState.PUBLISHED)),
                () -> assertThrows(IllegalArgumentException.class, () -> new ArchiveRecord("L1",
                        ArchiveReasonGroup.AGREEMENT_ENDED, null, "U1", AT, ListingState.PUBLISHED)),
                () -> assertThrows(IllegalArgumentException.class, () -> new ArchiveRecord("L1",
                        ArchiveReasonGroup.AGREEMENT_ENDED, NOTE, null, AT, ListingState.PUBLISHED)),
                () -> assertThrows(IllegalArgumentException.class, () -> new ArchiveRecord(null,
                        ArchiveReasonGroup.UNIT_LET, NOTE, "U1", AT, ListingState.PUBLISHED)),
                () -> assertThrows(IllegalArgumentException.class, () -> new ArchiveRecord("L1", null, NOTE, "U1", AT,
                        ListingState.PUBLISHED)),
                () -> assertThrows(IllegalArgumentException.class, () -> new ArchiveRecord("L1",
                        ArchiveReasonGroup.UNIT_LET, NOTE, "U1", null, ListingState.PUBLISHED)),
                () -> assertThrows(IllegalArgumentException.class, () -> new ArchiveRecord("L1",
                        ArchiveReasonGroup.UNIT_LET, NOTE, "U1", AT, null)));
        ArchiveRecord system = ArchiveRecord.bySystem("L1", AT, ListingState.URGENTLY_UNPUBLISHED);
        assertEquals(new ArchiveRecord("L1", ArchiveReasonGroup.AGREEMENT_ENDED, null, null, AT,
                ListingState.URGENTLY_UNPUBLISHED), system);
    }

    @Test
    void archiveRecord_stateBefore_onlyTheFourUnarchived() {
        for (ListingState state : List.of(ListingState.UNPUBLISHED, ListingState.PUBLISHED, ListingState.PAUSED,
                ListingState.URGENTLY_UNPUBLISHED)) {
            assertEquals(state, ArchiveRecord.byPerson("L1", ArchiveReasonGroup.UNIT_LET, null, "U1", AT, state)
                    .stateBefore());
        }
        assertThrows(IllegalArgumentException.class, () -> ArchiveRecord.byPerson("L1", ArchiveReasonGroup.UNIT_LET,
                null, "U1", AT, ListingState.ARCHIVED));
        assertThrows(IllegalArgumentException.class, () -> ArchiveRecord.bySystem("L1", AT, ListingState.ARCHIVED));
    }

    @Test
    void archiveRecord_toString_namesNoNote() {
        ArchiveRecord record = ArchiveRecord.byPerson("L1", ArchiveReasonGroup.OTHER, NOTE, "U1", AT,
                ListingState.PUBLISHED);

        assertEquals("ArchiveRecord[L1]", record.toString());
        assertFalse(record.toString().contains("riêng"));
    }

    @Test
    void takedownMarkAndHandling_toString_namesNoNote() {
        TakedownMark mark = new TakedownMark("T1", "L1", ListingCode.of("TD-9JMJ-99P5"),
                TakedownReasonGroup.SUSPECTED_FRAUD, NOTE, "U1", AT);
        TakedownHandling handling = new TakedownHandling("T1", "L2", 2, NOTE, "U2", AT);

        assertEquals("TakedownMark[T1]", mark.toString());
        assertEquals("TakedownHandling[T1]", handling.toString());
        assertFalse(mark.toString().contains("riêng"));
        assertFalse(handling.toString().contains("riêng"));
    }

    @Test
    void stopNoteOfOrNull_blankOfEveryKind_none() {
        assertAll(
                () -> assertNull(StopNote.ofOrNull(null)),
                () -> assertNull(StopNote.ofOrNull("")),
                () -> assertNull(StopNote.ofOrNull(" \n ")),
                () -> assertNull(StopNote.ofOrNull(" \u00A0\u3000")),
                () -> assertEquals(new StopNote("Ghi chú"), StopNote.ofOrNull(" Ghi chú ")),
                () -> assertThrows(IllegalArgumentException.class, () -> StopNote.ofOrNull("a".repeat(1001))));
    }

    @Test
    void takedownEntry_reinstated_whenClosed() {
        TakedownRecord open = TakedownRecord.opened("T1", "L1", TakedownReasonGroup.COMPLAINT, NOTE, "U1", AT,
                ListingState.PUBLISHED);
        TakedownRecord closed = open.reinstated("U2", AT.plusSeconds(60), NOTE);

        assertFalse(new TakedownEntry(open, false).reinstated());
        assertTrue(new TakedownEntry(closed, true).reinstated());
        assertTrue(new TakedownEntry(closed, true).markHandled());
    }

    @Test
    void historyActions_threeNew_present() {
        assertAll(
                () -> assertEquals("LISTING_ARCHIVED", ListingHistoryAction.valueOf("LISTING_ARCHIVED").name()),
                () -> assertEquals("REVISION_CANCELLED_ON_ARCHIVE",
                        ListingHistoryAction.valueOf("REVISION_CANCELLED_ON_ARCHIVE").name()),
                () -> assertEquals("TAKEDOWN_MARKS_HANDLED",
                        ListingHistoryAction.valueOf("TAKEDOWN_MARKS_HANDLED").name()));
    }
}
