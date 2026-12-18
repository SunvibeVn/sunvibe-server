package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.domain.model.listing.DisplayReason;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;

import java.time.LocalDate;

/**
 * The filters and the cursor of the internal listing list (listing-publish E06-S16a spec E06S16a-D4, D5): seven optional
 * filters, combined with AND, each one predicate on a row's answer; a null filter selects every row.
 *
 * @param stateOrNull             the effective state
 * @param visibleOrNull           whether the row is shown publicly now
 * @param reasonOrNull            one reason the row's answer holds
 * @param reconfirmationDueOrNull the reconfirmation flag of the row
 * @param takedownMarkedOrNull    whether an earlier listing of the unit and mode left an open takedown mark
 * @param agreementEndFromOrNull  inclusive lower bound of E05's end date; a row without one matches no bound
 * @param agreementEndToOrNull    inclusive upper bound of E05's end date
 * @param cursorOrNull            the {@code nextCursor} of the answer before: rows strictly below that id
 */
public record ListingListQuery(ListingState stateOrNull, Boolean visibleOrNull, DisplayReason reasonOrNull,
                               Boolean reconfirmationDueOrNull, Boolean takedownMarkedOrNull,
                               LocalDate agreementEndFromOrNull, LocalDate agreementEndToOrNull, String cursorOrNull) {

    /** How many of the seven filters are set; the cursor is no filter. */
    public int filterCount() {
        int count = 0;
        for (Object filter : new Object[]{stateOrNull, visibleOrNull, reasonOrNull, reconfirmationDueOrNull,
                takedownMarkedOrNull, agreementEndFromOrNull, agreementEndToOrNull}) {
            if (filter != null) {
                count++;
            }
        }
        return count;
    }
}
