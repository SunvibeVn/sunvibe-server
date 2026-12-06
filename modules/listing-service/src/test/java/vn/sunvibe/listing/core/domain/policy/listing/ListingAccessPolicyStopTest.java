package vn.sunvibe.listing.core.domain.policy.listing;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Who pauses and resumes, and who urgently unpublishes (listing BR-16; listing-publish US-8 AC-1 to AC-3; E06-S8 spec
 * E06S8-D2; plan E06S8-P9): a manager (SALE_LEADER, SALES_MANAGER, ADMIN) or the assigned SALE or SALE_LEADER pauses; a
 * listing reviewer also urgently unpublishes; a customer and a SALE who is not the assignee do neither. Authorities are
 * expanded, as the resolver passes them.
 */
class ListingAccessPolicyStopTest {

    private static final Set<String> SALE = Set.of("ROLE_SALE");
    private static final Set<String> LEADER = Set.of("ROLE_SALE_LEADER", "ROLE_SALE");
    private static final Set<String> MANAGER = Set.of("ROLE_SALES_MANAGER", "ROLE_SALE_LEADER", "ROLE_SALE");
    private static final Set<String> ADMIN = Set.of("ROLE_ADMIN", "ROLE_SALE_LEADER", "ROLE_SALES_MANAGER");
    private static final Set<String> REVIEWER = Set.of("ROLE_LISTING_REVIEWER");
    private static final Set<String> CUSTOMER = Set.of("ROLE_CUSTOMER");

    @Test
    void mayPause_managersOrAssignedSale_true() {
        for (Set<String> manager : java.util.List.of(LEADER, MANAGER, ADMIN)) {
            assertTrue(ListingAccessPolicy.mayPause(manager, "M1", "S1"), manager.toString());
            assertTrue(ListingAccessPolicy.mayPause(manager, "M1", null), manager + " no assignee");
        }
        assertTrue(ListingAccessPolicy.mayPause(SALE, "S1", "S1"), "the assigned SALE");
        assertTrue(ListingAccessPolicy.mayPause(LEADER, "L1", "L1"), "the assigned SALE_LEADER");
    }

    @Test
    void mayPause_reviewerCustomerOrOtherSale_false() {
        assertFalse(ListingAccessPolicy.mayPause(REVIEWER, "R1", "S1"), "reviewer");
        assertFalse(ListingAccessPolicy.mayPause(REVIEWER, "R1", "R1"), "reviewer who is the assignee");
        assertFalse(ListingAccessPolicy.mayPause(CUSTOMER, "C1", "C1"), "customer");
        assertFalse(ListingAccessPolicy.mayPause(SALE, "S2", "S1"), "another SALE");
        assertFalse(ListingAccessPolicy.mayPause(SALE, "S1", null), "a SALE with no assignee");
        assertFalse(ListingAccessPolicy.mayPause(Set.of(), "S1", "S1"), "no role");
        assertFalse(ListingAccessPolicy.mayPause(null, "S1", "S1"), "no authorities");
    }

    @Test
    void mayTakeDown_mayPauseOrReviewer_true() {
        for (Set<String> manager : java.util.List.of(LEADER, MANAGER, ADMIN)) {
            assertTrue(ListingAccessPolicy.mayTakeDown(manager, "M1", "S1"), manager.toString());
        }
        assertTrue(ListingAccessPolicy.mayTakeDown(SALE, "S1", "S1"), "the assigned SALE");
        assertTrue(ListingAccessPolicy.mayTakeDown(REVIEWER, "R1", "S1"), "reviewer");
        assertTrue(ListingAccessPolicy.mayTakeDown(REVIEWER, "R1", null), "reviewer, no assignee");
        assertFalse(ListingAccessPolicy.mayTakeDown(CUSTOMER, "C1", "C1"), "customer");
        assertFalse(ListingAccessPolicy.mayTakeDown(SALE, "S2", "S1"), "another SALE");
        assertFalse(ListingAccessPolicy.mayTakeDown(Set.of(), "S1", "S1"), "no role");
    }
}
