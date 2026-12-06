package vn.sunvibe.listing.core.domain.model.listing;

import java.time.Instant;

/**
 * One pause of a listing (listing-publish US-8 AC-1, AC-2, AC-5, BR-12; E06-S8 spec E06S8-D4; plan E06S8-P2): who paused
 * it, when and why, open until a resume closes it once with who and when. The rules of the table's CHECKs hold here too:
 * every part of the open record present, the close's two parts both or neither, the close not before the open.
 */
public record PauseRecord(String id, String listingId, PauseReasonGroup reasonGroup, StopNote note, String pausedBy,
                          Instant pausedAt, String resumedByOrNull, Instant resumedAtOrNull) {

    public PauseRecord {
        if (id == null || listingId == null || reasonGroup == null || note == null || pausedBy == null
                || pausedAt == null) {
            throw new IllegalArgumentException("a pause names its listing, group, note, actor and time");
        }
        if ((resumedByOrNull == null) != (resumedAtOrNull == null)) {
            throw new IllegalArgumentException("a resume names both its actor and its time");
        }
        if (resumedAtOrNull != null && resumedAtOrNull.isBefore(pausedAt)) {
            throw new IllegalArgumentException("a pause is not resumed before it began");
        }
    }

    /** A new open pause. */
    public static PauseRecord opened(String id, String listingId, PauseReasonGroup reasonGroup, StopNote note,
                                     String pausedBy, Instant pausedAt) {
        return new PauseRecord(id, listingId, reasonGroup, note, pausedBy, pausedAt, null, null);
    }

    /** True until the resume. */
    public boolean open() {
        return resumedAtOrNull == null;
    }

    /** This pause closed by the resume of the actor at that time; a closed pause is not resumed again. */
    public PauseRecord resumed(String by, Instant at) {
        if (!open()) {
            throw new IllegalStateException("a pause is resumed once");
        }
        return new PauseRecord(id, listingId, reasonGroup, note, pausedBy, pausedAt, by, at);
    }
}
