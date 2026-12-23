package vn.sunvibe.listing.core.application.query;

import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;

import java.time.Instant;
import java.util.List;

/**
 * One page of a listing's history (listing-publish E06-S16a spec E06S16a-D6, D7, D8): at most 50 rows, newest first,
 * then by row id; {@code hasMore} and the last row's id when more remain. No user id, reason, note or content.
 */
public record ListingHistoryView(List<Item> items, boolean hasMore, String nextCursorOrNull) {

    public ListingHistoryView {
        items = List.copyOf(items);
    }

    /**
     * One row: the event, the revision it acts on, who acted and when.
     *
     * @param revisionNoOrNull the revision the event acts on; none for a listing-level event (E06S16a-D8)
     * @param actorNameOrNull  the staff actor's display name; null when the directory does not know the account or the
     *                         caller may not see it named (E06S16a-D7), and for the system
     * @param system           the row has no actor: an automatic try or the system's archive
     */
    public record Item(ListingHistoryAction action, Integer revisionNoOrNull, String actorNameOrNull, boolean system,
                       Instant occurredAt) {

        /** Without the actor's name, which no log line may hold (listing-publish US-10 AC-4). */
        @Override
        public String toString() {
            return "Item[action=" + action + ", revisionNo=" + revisionNoOrNull + ", system=" + system
                    + ", occurredAt=" + occurredAt + "]";
        }
    }
}
