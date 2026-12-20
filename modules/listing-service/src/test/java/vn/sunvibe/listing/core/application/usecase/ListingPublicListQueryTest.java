package vn.sunvibe.listing.core.application.usecase;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.domain.model.listing.PublicListOrder;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The query of the public list (listing-search E07-S8 spec 5.1, E07S8-D8): the record keeps its own copy of the wards,
 * refuses a null order, and the unfiltered query reads only its page in the default order.
 */
class ListingPublicListQueryTest {

    @Test
    void query_wardCodes_copiedNotShared() {
        List<String> wards = new ArrayList<>(List.of("20194", "20242"));

        ListingPublicListQuery query = new ListingPublicListQuery(1, "48", wards, PublicListOrder.RENT_ASC);
        wards.add("20197");

        assertEquals(List.of("20194", "20242"), query.wardCodes());
        assertThrows(UnsupportedOperationException.class, () -> query.wardCodes().add("20197"));
    }

    @Test
    void query_nullOrder_refused() {
        assertThrows(NullPointerException.class, () -> new ListingPublicListQuery(1, "48", List.of(), null));
    }

    @Test
    void unfiltered_pageOnlyDefaultOrder() {
        assertEquals(new ListingPublicListQuery(3, null, List.of(), PublicListOrder.LATEST_CONFIRMED),
                ListingPublicListQuery.unfiltered(3));
    }
}
