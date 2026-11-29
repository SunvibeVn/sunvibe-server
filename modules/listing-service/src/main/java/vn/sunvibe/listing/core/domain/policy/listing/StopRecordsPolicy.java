package vn.sunvibe.listing.core.domain.policy.listing;

import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.repository.OpenStops;

/**
 * The invariant between a listing's open stop records and its stored state (listing-publish E06-S8 spec E06S8-D4, checked
 * at E06S8-D5 step 9): an open takedown exists exactly when the state is Urgently unpublished; an open pause exists
 * exactly when the state is Paused, or Urgently unpublished from Paused; both records, when present, belong to one
 * listing. Pure: the command reads the records before the row, so a broken invariant on the caller's version is a
 * defect, never a race.
 */
public final class StopRecordsPolicy {

    private StopRecordsPolicy() {
    }

    /** True when the open records and the stored state belong together. */
    public static boolean consistent(OpenStops stops, ListingState storedState) {
        if (stops.pauseOrNull() != null && stops.takedownOrNull() != null
                && !stops.pauseOrNull().listingId().equals(stops.takedownOrNull().listingId())) {
            return false;
        }
        boolean takedownDue = storedState == ListingState.URGENTLY_UNPUBLISHED;
        if ((stops.takedownOrNull() != null) != takedownDue) {
            return false;
        }
        boolean pauseDue = storedState == ListingState.PAUSED
                || (takedownDue && stops.takedownOrNull().stateBefore() == ListingState.PAUSED);
        return (stops.pauseOrNull() != null) == pauseDue;
    }
}
