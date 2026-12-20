package vn.sunvibe.listing.core.domain.repository;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.domain.model.listing.PublicListOrder;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The place filters and the order of the public list's candidate statement (listing-search E07-S8 spec 5.1, E07S8-D8):
 * each ward counts once, in its first order (listing-search BR-6, E-13), at most ten after that; a null ward list or
 * order is refused; the constant without a filter reads every place in the default order.
 */
class PublicListCriteriaTest {

    @Test
    void criteria_repeatedWards_eachOnceInFirstOrder() {
        PublicListCriteria criteria = new PublicListCriteria("48", List.of("20242", "20194", "20242"),
                PublicListOrder.LATEST_CONFIRMED);

        assertEquals(List.of("20242", "20194"), criteria.wardCodes());
    }

    @Test
    void criteria_tenDistinctAfterDuplicates_accepted() {
        List<String> wards = new ArrayList<>();
        for (int ward = 1; ward <= 10; ward++) {
            wards.add("2019" + (ward - 1));
        }
        wards.add(3, "20190");
        wards.add("20195");

        PublicListCriteria criteria = new PublicListCriteria("48", wards, PublicListOrder.RENT_ASC);

        assertEquals(12, wards.size());
        assertEquals(List.of("20190", "20191", "20192", "20193", "20194", "20195", "20196", "20197", "20198",
                "20199"), criteria.wardCodes());
    }

    @Test
    void criteria_elevenDistinctWards_refused() {
        List<String> wards = new ArrayList<>();
        for (int ward = 0; ward < 11; ward++) {
            wards.add("201" + (90 + ward));
        }

        assertThrows(IllegalArgumentException.class,
                () -> new PublicListCriteria("48", wards, PublicListOrder.LATEST_CONFIRMED));
    }

    @Test
    void criteria_nullOrderOrWards_refused() {
        assertAll(
                () -> assertThrows(NullPointerException.class,
                        () -> new PublicListCriteria("48", List.of("20194"), null)),
                () -> assertThrows(NullPointerException.class,
                        () -> new PublicListCriteria("48", null, PublicListOrder.RENT_DESC)));
    }

    @Test
    void none_noPlaceDefaultOrder() {
        PublicListCriteria none = PublicListCriteria.NONE;

        assertAll(
                () -> assertNull(none.provinceCodeOrNull()),
                () -> assertTrue(none.wardCodes().isEmpty()),
                () -> assertEquals(PublicListOrder.LATEST_CONFIRMED, none.order()));
    }
}
