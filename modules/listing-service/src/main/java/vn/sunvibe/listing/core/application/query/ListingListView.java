package vn.sunvibe.listing.core.application.query;

import vn.sunvibe.listing.core.domain.model.listing.AgreementReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.DisplayReason;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * One answer of the internal listing list (listing-publish E06-S16a spec E06S16a-D2, D4): at most 50 rows in the
 * caller's scope, newest id first; {@code hasMore} when rows may remain, with the cursor of the next answer when the
 * caller may be given one.
 */
public record ListingListView(List<Item> items, boolean hasMore, String nextCursorOrNull) {

    public ListingListView {
        items = List.copyOf(items);
    }

    /**
     * One listing's row (E06S16a-D2): its effective state and the verdict of its display conditions now.
     *
     * @param visible                shown publicly now: Published, a publication row and no reason
     * @param conditionsRead         false when a fact of the row could not be read; then no reason but the state's
     * @param reasons                the reasons that stop its live revision from being shown, in their fixed order
     * @param reasonGroups           E05's reason groups, only when {@code reasons} holds {@code ADVERTISING_RIGHT}
     * @param agreementEndDateOrNull E05's end date of the agreement, as read; null when E05 gives none
     */
    public record Item(String listingId, String code, ListingState state, Instant createdAt, boolean visible,
                       boolean conditionsRead, List<DisplayReason> reasons, List<AgreementReasonGroup> reasonGroups,
                       boolean reconfirmationDue, boolean takedownMarked, LocalDate agreementEndDateOrNull) {

        public Item {
            reasons = List.copyOf(reasons);
            reasonGroups = List.copyOf(reasonGroups);
        }
    }
}
