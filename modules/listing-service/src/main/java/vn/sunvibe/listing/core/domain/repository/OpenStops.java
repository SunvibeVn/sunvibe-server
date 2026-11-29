package vn.sunvibe.listing.core.domain.repository;

import vn.sunvibe.listing.core.domain.model.listing.PauseRecord;
import vn.sunvibe.listing.core.domain.model.listing.TakedownRecord;

/**
 * The open stop records of a listing (listing-publish E06-S8 spec E06S8-D4, D5 step 4; plan E06S8-P2): its open pause
 * and its open takedown, each possibly none, each open when present.
 */
public record OpenStops(PauseRecord pauseOrNull, TakedownRecord takedownOrNull) {

    /** A listing with no open record. */
    public static final OpenStops NONE = new OpenStops(null, null);

    public OpenStops {
        if (pauseOrNull != null && !pauseOrNull.open()) {
            throw new IllegalArgumentException("the open stops hold an open pause only");
        }
        if (takedownOrNull != null && !takedownOrNull.open()) {
            throw new IllegalArgumentException("the open stops hold an open takedown only");
        }
    }
}
