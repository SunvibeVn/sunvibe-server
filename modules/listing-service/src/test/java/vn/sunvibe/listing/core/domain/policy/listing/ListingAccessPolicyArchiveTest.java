package vn.sunvibe.listing.core.domain.policy.listing;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Who archives a listing (listing BR-16 "Lưu trữ: Sale phụ trách, quản lý"; listing-publish US-9 AC-2; E06-S9 spec
 * E06S9-D2): the rule of {@code mayPause}, a manager for any listing or the assigned SALE or SALE_LEADER; a listing
 * reviewer, a customer and any other Sale may not.
 */
class ListingAccessPolicyArchiveTest {

    @Test
    void mayArchive_managersEveryListing_saleAndLeaderAsAssignee() {
        assertAll(
                () -> assertTrue(ListingAccessPolicy.mayArchive(Set.of("ROLE_SALE_LEADER"), "M1", "S1")),
                () -> assertTrue(ListingAccessPolicy.mayArchive(Set.of("ROLE_SALES_MANAGER"), "M1", "S1")),
                () -> assertTrue(ListingAccessPolicy.mayArchive(Set.of("ROLE_ADMIN"), "M1", "S1")),
                () -> assertTrue(ListingAccessPolicy.mayArchive(Set.of("ROLE_SALES_MANAGER"), "M1", null)),
                () -> assertTrue(ListingAccessPolicy.mayArchive(Set.of("ROLE_SALE"), "S1", "S1")),
                () -> assertTrue(ListingAccessPolicy.mayArchive(Set.of("ROLE_SALE_LEADER"), "S1", "S1")));
    }

    @Test
    void mayArchive_reviewerCustomerOrOtherSale_false() {
        assertAll(
                () -> assertFalse(ListingAccessPolicy.mayArchive(Set.of("ROLE_LISTING_REVIEWER"), "R1", "S1")),
                () -> assertFalse(ListingAccessPolicy.mayArchive(Set.of("ROLE_CUSTOMER"), "C1", "S1")),
                () -> assertFalse(ListingAccessPolicy.mayArchive(Set.of("ROLE_SALE"), "S2", "S1")),
                () -> assertFalse(ListingAccessPolicy.mayArchive(Set.of("ROLE_SALE"), "S2", null)),
                () -> assertFalse(ListingAccessPolicy.mayArchive(Set.of(), "S1", "S1")));
    }
}
