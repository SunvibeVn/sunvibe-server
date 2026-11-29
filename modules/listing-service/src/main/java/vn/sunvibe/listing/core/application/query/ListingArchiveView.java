package vn.sunvibe.listing.core.application.query;

import vn.sunvibe.listing.core.domain.model.listing.ArchiveReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;

import java.time.Instant;

/**
 * Whether and why a listing is archived, for the staff who may read it (listing-publish US-9 AC-2, AC-3; E06-S9 spec
 * E06S9-D12): {@code archived}; for a stored archive with its record, its group, private note, the time it was stored,
 * whether the system archived it and the state it left; for an archive read from E05's ended agreement, the system's
 * group alone; for an archive nobody recorded, nothing more. {@code viewerMayArchive} is a hint for an unarchived listing:
 * the command decides. No user id. The text names no note.
 */
public record ListingArchiveView(String listingId, boolean archived, ArchiveReasonGroup reasonGroupOrNull,
                                 String noteOrNull, Instant archivedAtOrNull, Boolean bySystemOrNull,
                                 ListingState stateBeforeOrNull, boolean viewerMayArchive) {

    /** E06S9-D12 answers 2 and 4: archived, every other field null. */
    public static ListingArchiveView archivedWithoutRecord(String listingId) {
        return new ListingArchiveView(listingId, true, null, null, null, null, null, false);
    }

    /** E06S9-D12 answer 5: not archived; the viewer's hint. */
    public static ListingArchiveView unarchived(String listingId, boolean viewerMayArchive) {
        return new ListingArchiveView(listingId, false, null, null, null, null, null, viewerMayArchive);
    }

    @Override
    public String toString() {
        return "ListingArchiveView[" + listingId + ", " + archived + "]";
    }
}
