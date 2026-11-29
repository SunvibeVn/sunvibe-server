package vn.sunvibe.listing.core.domain.policy.listing;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.PauseReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.PauseRecord;
import vn.sunvibe.listing.core.domain.model.listing.StopNote;
import vn.sunvibe.listing.core.domain.model.listing.TakedownReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.TakedownRecord;
import vn.sunvibe.listing.core.domain.repository.OpenStops;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The invariant between a listing's open stop records and its stored state (listing-publish E06-S8 spec E06S8-D4, ST-16):
 * an open takedown exactly when Urgently unpublished; an open pause exactly when Paused, or Urgently unpublished from
 * Paused. Every pair of records against every state, the answer read from the table below, not from the rule.
 */
class StopRecordsPolicyTest {

    private static final Instant AT = Instant.parse("2026-11-29T03:00:00Z");
    private static final StopNote NOTE = StopNote.of("Ghi chú");

    /** The consistent rows, as "pause | the takedown's state before (or -) | stored state"; every other row is not. */
    private static final Set<String> CONSISTENT = Set.of(
            "- | - | UNPUBLISHED",
            "- | - | PUBLISHED",
            "- | - | ARCHIVED",
            "pause | - | PAUSED",
            "- | UNPUBLISHED | URGENTLY_UNPUBLISHED",
            "- | PUBLISHED | URGENTLY_UNPUBLISHED",
            "pause | PAUSED | URGENTLY_UNPUBLISHED");

    @Test
    void consistent_everyPairOfRecordsAndState_asTheInvariant() {
        List<ListingState> statesBefore = new ArrayList<>(Arrays.asList((ListingState) null));
        statesBefore.addAll(List.of(ListingState.UNPUBLISHED, ListingState.PUBLISHED, ListingState.PAUSED));
        int rows = 0;
        for (boolean paused : List.of(false, true)) {
            for (ListingState before : statesBefore) {
                for (ListingState state : ListingState.values()) {
                    OpenStops stops = new OpenStops(paused ? pause("L1") : null, before == null ? null
                            : takedown("L1", before));
                    String row = (paused ? "pause" : "-") + " | " + (before == null ? "-" : before.name()) + " | "
                            + state.name();
                    assertEquals(CONSISTENT.contains(row), StopRecordsPolicy.consistent(stops, state), row);
                    rows++;
                }
            }
        }
        assertEquals(40, rows);
    }

    @Test
    void consistent_recordsOfTwoListings_false() {
        assertFalse(StopRecordsPolicy.consistent(new OpenStops(pause("L1"), takedown("L2", ListingState.PAUSED)),
                ListingState.URGENTLY_UNPUBLISHED));
    }

    private static PauseRecord pause(String listingId) {
        return PauseRecord.opened("P1", listingId, PauseReasonGroup.OTHER, NOTE, "S1", AT);
    }

    private static TakedownRecord takedown(String listingId, ListingState stateBefore) {
        return TakedownRecord.opened("T1", listingId, TakedownReasonGroup.COMPLAINT, NOTE, "R1", AT, stateBefore);
    }
}
