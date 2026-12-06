package vn.sunvibe.listing.core.application.query;

import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.PauseReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.ReviewIneligibility;
import vn.sunvibe.listing.core.domain.model.listing.TakedownReasonGroup;

import java.time.Instant;
import java.util.List;

/**
 * What stops a listing, for the staff who read it (listing-publish US-8 AC-1 to AC-4, BR-12, BR-17; E06-S8 spec
 * E06S8-D10): the effective state and data version, the open pause and takedown with their notes, the live and approved
 * revision numbers, the viewer's hints and the reasons the viewer may not reinstate (only for an urgently unpublished
 * listing). No user id. The hints are hints: the command decides. An archived listing answers no record, no number,
 * every hint false and no reason. The text names no note.
 */
public record ListingStopsView(String listingId, ListingState state, long dataVersion, Pause pauseOrNull,
                               Takedown takedownOrNull, Integer liveRevisionNoOrNull, Integer approvedRevisionNoOrNull,
                               boolean viewerMayPause, boolean viewerMayResume, boolean viewerMayTakeDown,
                               boolean viewerMayReinstate, List<ReviewIneligibility> reinstateNotEligibleReasons) {

    public ListingStopsView {
        reinstateNotEligibleReasons = List.copyOf(reinstateNotEligibleReasons);
    }

    @Override
    public String toString() {
        return "ListingStopsView[" + listingId + ", " + state + ", " + dataVersion + "]";
    }

    /** The open pause: its group, its private note and when it began. */
    public record Pause(PauseReasonGroup reasonGroup, String note, Instant pausedAt) {

        @Override
        public String toString() {
            return "Pause[" + reasonGroup + ", " + pausedAt + "]";
        }
    }

    /** The open takedown: its group, its private note, when it began and the state a reinstatement returns to. */
    public record Takedown(TakedownReasonGroup reasonGroup, String note, Instant takenDownAt, ListingState stateBefore) {

        @Override
        public String toString() {
            return "Takedown[" + reasonGroup + ", " + takenDownAt + ", " + stateBefore + "]";
        }
    }
}
