package vn.sunvibe.listing.core.application.usecase;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.domain.model.listing.PublicListOrder;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The query of the public list (listing-search E07-S8 spec 5.1, E07S8-D8; E07-S9 spec 5.1, E07S9-D1): the record keeps
 * its own copy of the wards, refuses a null order and a negative rent, and the unfiltered query reads only its page in
 * the default order.
 */
class ListingPublicListQueryTest {

    @Test
    void query_wardCodes_copiedNotShared() {
        List<String> wards = new ArrayList<>(List.of("20194", "20242"));

        ListingPublicListQuery query = new ListingPublicListQuery(1, "48", wards, null, null,
                PublicListOrder.RENT_ASC);
        wards.add("20197");

        assertEquals(List.of("20194", "20242"), query.wardCodes());
        assertThrows(UnsupportedOperationException.class, () -> query.wardCodes().add("20197"));
    }

    @Test
    void query_nullOrder_refused() {
        assertThrows(NullPointerException.class,
                () -> new ListingPublicListQuery(1, "48", List.of(), null, null, null));
    }

    /** listing-search E07-S9 spec 5.1 (E07S9-D1): a rent below nothing is no bound of a rent, on either end. */
    @Test
    void query_negativeRent_refused() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> rents(-1L, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> rents(null, -1L)));
    }

    /** Spec 5.1: 0, equal ends and a lower end above the upper one (it matches nothing) are kept as given. */
    @Test
    void query_zeroEqualOrInvertedRents_keptAsGiven() {
        assertAll(
                () -> assertEquals(List.of(0L, 0L), List.of(rents(0L, 0L).rentFromOrNull(), rents(0L, 0L).rentToOrNull())),
                () -> assertEquals(List.of(8_000_000L, 5_000_000L), List.of(
                        rents(8_000_000L, 5_000_000L).rentFromOrNull(), rents(8_000_000L, 5_000_000L).rentToOrNull())));
    }

    @Test
    void unfiltered_pageOnlyDefaultOrder() {
        assertEquals(new ListingPublicListQuery(3, null, List.of(), null, null, PublicListOrder.LATEST_CONFIRMED),
                ListingPublicListQuery.unfiltered(3));
    }

    private static ListingPublicListQuery rents(Long fromOrNull, Long toOrNull) {
        return new ListingPublicListQuery(1, null, List.of(), fromOrNull, toOrNull, PublicListOrder.LATEST_CONFIRMED);
    }
}
