package vn.sunvibe.listing.core.domain.model.listing;

import java.time.Instant;
import java.util.Set;

/**
 * One urgent unpublish of a listing (listing-publish US-8 AC-3, AC-4, AC-5, BR-12; E06-S8 spec E06S8-D4; plan
 * E06S8-P2): who took it down, when, why and the state it left, open until a reinstatement closes it once with who, when
 * and its note. The rules of the table's CHECKs hold here too: every part of the open record present, the state before
 * one of Unpublished, Published and Paused, the close's three parts all or none, the close not before the open.
 */
public record TakedownRecord(String id, String listingId, TakedownReasonGroup reasonGroup, StopNote note,
                             String takenDownBy, Instant takenDownAt, ListingState stateBefore,
                             String reinstatedByOrNull, Instant reinstatedAtOrNull,
                             StopNote reinstatementNoteOrNull) {

    /** listing-publish US-8 AC-3: the states an urgent unpublish leaves, and so the states a reinstatement returns to. */
    private static final Set<ListingState> STATES_BEFORE = Set.of(ListingState.UNPUBLISHED, ListingState.PUBLISHED,
            ListingState.PAUSED);

    public TakedownRecord {
        if (id == null || listingId == null || reasonGroup == null || note == null || takenDownBy == null
                || takenDownAt == null || stateBefore == null) {
            throw new IllegalArgumentException("a takedown names its listing, group, note, actor, time and state before");
        }
        if (!STATES_BEFORE.contains(stateBefore)) {
            throw new IllegalArgumentException("a takedown leaves Unpublished, Published or Paused");
        }
        boolean noClose = reinstatedByOrNull == null && reinstatedAtOrNull == null && reinstatementNoteOrNull == null;
        boolean fullClose = reinstatedByOrNull != null && reinstatedAtOrNull != null && reinstatementNoteOrNull != null;
        if (!noClose && !fullClose) {
            throw new IllegalArgumentException("a reinstatement names its actor, its time and its note");
        }
        if (reinstatedAtOrNull != null && reinstatedAtOrNull.isBefore(takenDownAt)) {
            throw new IllegalArgumentException("a takedown is not reinstated before it began");
        }
    }

    /** A new open takedown that left the state given. */
    public static TakedownRecord opened(String id, String listingId, TakedownReasonGroup reasonGroup, StopNote note,
                                        String takenDownBy, Instant takenDownAt, ListingState stateBefore) {
        return new TakedownRecord(id, listingId, reasonGroup, note, takenDownBy, takenDownAt, stateBefore, null, null,
                null);
    }

    /** True until the reinstatement. */
    public boolean open() {
        return reinstatedAtOrNull == null;
    }

    /** This takedown closed by the reinstatement of the actor at that time, with its note; closed only once. */
    public TakedownRecord reinstated(String by, Instant at, StopNote reinstatementNote) {
        if (!open()) {
            throw new IllegalStateException("a takedown is reinstated once");
        }
        return new TakedownRecord(id, listingId, reasonGroup, note, takenDownBy, takenDownAt, stateBefore, by, at,
                reinstatementNote);
    }
}
