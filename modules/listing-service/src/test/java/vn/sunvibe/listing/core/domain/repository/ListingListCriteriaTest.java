package vn.sunvibe.listing.core.domain.repository;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The SQL conditions of the internal list (listing-publish E06-S16a spec E06S16a-D5): Archived has no stored-state
 * condition, and the constant without a condition sets none.
 */
class ListingListCriteriaTest {

    @Test
    void new_archivedStoredState_refused() {
        assertThrows(IllegalArgumentException.class,
                () -> new ListingListCriteria(ListingState.ARCHIVED, false, false, false, null, null, null));
    }

    @Test
    void none_noCondition() {
        ListingListCriteria none = ListingListCriteria.NONE;
        assertAll(
                () -> assertNull(none.storedStateOrNull()),
                () -> assertFalse(none.storedNotArchived()),
                () -> assertFalse(none.withPublication()),
                () -> assertFalse(none.withLiveRevision()),
                () -> assertNull(none.notFreshBoundOrNull()),
                () -> assertNull(none.confirmedOnOrBeforeOrNull()),
                () -> assertNull(none.takedownMarkedOrNull()));
    }
}
