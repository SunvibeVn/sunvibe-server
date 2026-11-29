package vn.sunvibe.listing.core.domain.model.listing;

import java.time.Instant;

/**
 * The handling of one takedown mark by an approval (listing-publish BR-12; E06-S9 spec E06S9-D11; plan E06S9-P2): the
 * takedown handled, the approving listing and revision, the handling note, the reviewer and the time. One per takedown,
 * insert-only. The note is private staff text (listing BR-2): the text of this record names the takedown only.
 */
public record TakedownHandling(String takedownId, String listingId, int revisionNo, StopNote note, String handledBy,
                               Instant handledAt) {

    public TakedownHandling {
        if (takedownId == null || listingId == null || note == null || handledBy == null || handledAt == null) {
            throw new IllegalArgumentException("a handling names its takedown, listing, note, actor and time");
        }
        if (revisionNo < 1) {
            throw new IllegalArgumentException("a handling names the approved revision");
        }
    }

    /** listing BR-2: the note never reaches a log through this text. */
    @Override
    public String toString() {
        return "TakedownHandling[" + takedownId + "]";
    }
}
