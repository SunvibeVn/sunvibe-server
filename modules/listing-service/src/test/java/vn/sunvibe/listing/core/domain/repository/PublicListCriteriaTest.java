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
 * The place and rent filters and the order of the public list's candidate statement (listing-search E07-S8 spec 5.1,
 * E07S8-D8; E07-S9 spec 5.1, E07S9-D1): each ward counts once, in its first order (listing-search BR-6, E-13), at most
 * ten after that; a null ward list or order and a negative rent are refused; the constant without a filter reads every
 * place and every rent in the default order.
 */
class PublicListCriteriaTest {

    @Test
    void criteria_repeatedWards_eachOnceInFirstOrder() {
        PublicListCriteria criteria = new PublicListCriteria("48", List.of("20242", "20194", "20242"), null, null,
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

        PublicListCriteria criteria = new PublicListCriteria("48", wards, null, null, PublicListOrder.RENT_ASC);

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
                () -> new PublicListCriteria("48", wards, null, null, PublicListOrder.LATEST_CONFIRMED));
    }

    @Test
    void criteria_nullOrderOrWards_refused() {
        assertAll(
                () -> assertThrows(NullPointerException.class,
                        () -> new PublicListCriteria("48", List.of("20194"), null, null, null)),
                () -> assertThrows(NullPointerException.class,
                        () -> new PublicListCriteria("48", null, null, null, PublicListOrder.RENT_DESC)));
    }

    /** listing-search E07-S9 spec 5.1 (E07S9-D1): a rent below nothing is no bound of a rent, on either end. */
    @Test
    void criteria_negativeRent_refused() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> rents(-1L, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> rents(null, -1L)));
    }

    /** Spec 5.1: 0, equal ends and a lower end above the upper one (it matches nothing) are kept as given. */
    @Test
    void criteria_zeroEqualOrInvertedRents_keptAsGiven() {
        assertAll(
                () -> assertEquals(List.of(0L, 0L), List.of(rents(0L, 0L).rentFromOrNull(), rents(0L, 0L).rentToOrNull())),
                () -> assertEquals(List.of(8_000_000L, 5_000_000L), List.of(
                        rents(8_000_000L, 5_000_000L).rentFromOrNull(), rents(8_000_000L, 5_000_000L).rentToOrNull())));
    }

    @Test
    void none_noPlaceDefaultOrder() {
        PublicListCriteria none = PublicListCriteria.NONE;

        assertAll(
                () -> assertNull(none.provinceCodeOrNull()),
                () -> assertTrue(none.wardCodes().isEmpty()),
                () -> assertNull(none.rentFromOrNull()),
                () -> assertNull(none.rentToOrNull()),
                () -> assertEquals(PublicListOrder.LATEST_CONFIRMED, none.order()));
    }

    private static PublicListCriteria rents(Long fromOrNull, Long toOrNull) {
        return new PublicListCriteria(null, List.of(), fromOrNull, toOrNull, PublicListOrder.LATEST_CONFIRMED);
    }
}
