package vn.sunvibe.listing.core.domain.repository;

import vn.sunvibe.listing.core.domain.model.listing.ListingState;

import java.time.LocalDate;

/**
 * The conditions the internal list's candidate statement adds, each only when set (listing-publish E06S16a-D5): a filter
 * whose answer needs a fact of the listing's own columns narrows the window by that fact, and no condition drops a row
 * the filter's predicate would keep. Conditions combine with AND.
 *
 * @param storedStateOrNull         only listings stored in that state; never Archived, which D5 gives no stored-state
 *                                  condition because an ended agreement reads Archived whatever the stored state
 * @param storedNotArchived         only listings whose stored state is not Archived
 * @param withPublication           only listings that have a publication row
 * @param withLiveRevision          only listings that have a live revision
 * @param notFreshBoundOrNull       only listings whose freshness does not hold on that earliest holding confirmation
 *                                  date: {@code (latest valid AND confirmed on >= bound) IS NOT TRUE}
 * @param confirmedOnOrBeforeOrNull only listings confirmed on or before that date
 * @param takedownMarkedOrNull      only listings with ({@code true}) or without ({@code false}) an open takedown mark
 */
public record ListingListCriteria(ListingState storedStateOrNull, boolean storedNotArchived, boolean withPublication,
                                  boolean withLiveRevision, LocalDate notFreshBoundOrNull,
                                  LocalDate confirmedOnOrBeforeOrNull, Boolean takedownMarkedOrNull) {

    /** No condition: every listing is a candidate. */
    public static final ListingListCriteria NONE = new ListingListCriteria(null, false, false, false, null, null, null);

    public ListingListCriteria {
        if (storedStateOrNull == ListingState.ARCHIVED) {
            throw new IllegalArgumentException("the list has no stored-state condition for Archived");
        }
    }
}
