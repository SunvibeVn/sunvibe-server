package vn.sunvibe.listing.core.domain.model.listing;

import java.time.Instant;

/**
 * An open takedown mark (listing-publish BR-12, US-8 AC-5; E06-S9 spec E06S9-D10; plan E06S9-P2): an open urgent
 * unpublish of another listing of the same unit and mode, created before the listing it marks, that no approval has
 * handled. It carries the takedown's id, its listing and code, its group, note, actor and time. The note is private staff
 * text (listing BR-2): the text of this record names the takedown only.
 */
public record TakedownMark(String takedownId, String listingId, ListingCode listingCode,
                           TakedownReasonGroup reasonGroup, StopNote note, String takenDownBy, Instant takenDownAt) {

    public TakedownMark {
        if (takedownId == null || listingId == null || listingCode == null || reasonGroup == null || note == null
                || takenDownBy == null || takenDownAt == null) {
            throw new IllegalArgumentException("a mark names its takedown, listing, code, group, note, actor and time");
        }
    }

    /** listing BR-2: the note never reaches a log through this text. */
    @Override
    public String toString() {
        return "TakedownMark[" + takedownId + "]";
    }
}
