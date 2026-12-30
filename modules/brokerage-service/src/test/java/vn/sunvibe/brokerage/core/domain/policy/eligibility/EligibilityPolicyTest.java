package vn.sunvibe.brokerage.core.domain.policy.eligibility;

import org.junit.jupiter.api.Test;
import vn.sunvibe.brokerage.core.domain.model.eligibility.ReasonGroup;
import vn.sunvibe.brokerage.core.domain.model.owner.OwnerRef;
import vn.sunvibe.brokerage.core.domain.policy.eligibility.EligibilityPolicy.Basis;
import vn.sunvibe.brokerage.core.domain.policy.eligibility.EligibilityPolicy.BasisUnit;
import vn.sunvibe.brokerage.core.domain.policy.eligibility.EligibilityPolicy.Holding;
import vn.sunvibe.brokerage.core.domain.policy.eligibility.EligibilityPolicy.Owner;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.brokerage.core.domain.model.eligibility.ReasonGroup.BASIS;
import static vn.sunvibe.brokerage.core.domain.model.eligibility.ReasonGroup.OWNER;
import static vn.sunvibe.brokerage.core.domain.model.eligibility.ReasonGroup.PROPERTY;
import static vn.sunvibe.brokerage.core.domain.model.eligibility.ReasonGroup.UNIT;

/**
 * The reason groups of one unit's agreement eligibility (brokerage-agreement US-1 AC-1, AC-2; BR-2, BR-3, BR-4, BR-16;
 * E05-S1 spec section 3.2, decisions S1-D3, S1-D4, S1-D5).
 */
class EligibilityPolicyTest {

    private static final OwnerRef LANDLORD = OwnerRef.user("U-OWNER");
    private static final OwnerRef RECORD = OwnerRef.party("P-OWNER");
    private static final Owner OK = new Owner(LANDLORD, List.of(new Holding(LANDLORD, "OWNER", "UNVERIFIED")), true);

    @Test
    void reasonGroups_usableBasisNoReasonOwnerPasses_none() {
        assertEquals(List.of(), EligibilityPolicy.reasonGroups("U1", usable(unit("U1")), OK));
    }

    @Test
    void reasonGroups_basisNotUsable_basis() {
        for (String state : Arrays.asList("SUSPENDED", "ENDED", "SOMETHING", null)) {
            Basis basis = new Basis(state, List.of(unit("U1")));

            assertEquals(List.of(BASIS), EligibilityPolicy.reasonGroups("U1", basis, OK), String.valueOf(state));
        }
    }

    @Test
    void reasonGroups_unitNotMapped_basis() {
        assertEquals(List.of(BASIS), EligibilityPolicy.reasonGroups("U9", usable(unit("U1")), OK));
    }

    @Test
    void reasonGroups_propertyStop_property() {
        assertEquals(List.of(PROPERTY), EligibilityPolicy.reasonGroups("U1", usable(unit("U1", "PROPERTY_STOP")), OK));
    }

    @Test
    void reasonGroups_restrictedOrUnitStop_unit() {
        assertEquals(List.of(UNIT), EligibilityPolicy.reasonGroups("U1", usable(unit("U1", "RESTRICTED")), OK));
        assertEquals(List.of(UNIT), EligibilityPolicy.reasonGroups("U1", usable(unit("U1", "UNIT_STOP")), OK));
        assertEquals(List.of(UNIT),
                EligibilityPolicy.reasonGroups("U1", usable(unit("U1", "RESTRICTED", "UNIT_STOP")), OK));
    }

    @Test
    void reasonGroups_unknownUnitReason_unit() {
        assertEquals(List.of(UNIT), EligibilityPolicy.reasonGroups("U1", usable(unit("U1", "NEW_REASON")), OK));
    }

    @Test
    void reasonGroups_availabilityDiffersOnly_none() {
        // brokerage-agreement BR-3 "Không chặn", D9-18: availability stops nothing in E05.
        assertEquals(List.of(),
                EligibilityPolicy.reasonGroups("U1", usable(unit("U1", "AVAILABILITY_DIFFERS")), OK));
    }

    @Test
    void reasonGroups_ownerChecks_owner() {
        Holding ownersRow = new Holding(LANDLORD, "OWNER", "UNVERIFIED");
        List<Owner> failing = List.of(
                new Owner(null, List.of(ownersRow), true),
                new Owner(LANDLORD, List.of(), true),
                new Owner(LANDLORD, List.of(new Holding(LANDLORD, "CO_OWNER", "UNVERIFIED")), true),
                new Owner(LANDLORD, List.of(new Holding(LANDLORD, "AUTHORIZED_REPRESENTATIVE", "UNVERIFIED")), true),
                new Owner(LANDLORD, List.of(ownersRow, new Holding(OwnerRef.user("U-OTHER"), "OWNER", "UNVERIFIED")), true),
                new Owner(LANDLORD, List.of(new Holding(LANDLORD, "OWNER", "REJECTED")), true),
                new Owner(LANDLORD, List.of(new Holding(LANDLORD, "SUBLESSOR", "UNVERIFIED")), true),
                new Owner(LANDLORD, List.of(new Holding(LANDLORD, "OWNER", "PENDING")), true),
                new Owner(LANDLORD, List.of(ownersRow), false));

        for (Owner owner : failing) {
            assertEquals(List.of(OWNER), EligibilityPolicy.reasonGroups("U1", usable(unit("U1")), owner),
                    owner.toString());
        }
    }

    @Test
    void reasonGroups_ownerUnverifiedOrVerified_passes() {
        Holding unverified = new Holding(LANDLORD, "OWNER", "UNVERIFIED");
        Holding verified = new Holding(LANDLORD, "OWNER", "VERIFIED");
        for (List<Holding> holdings : List.of(List.of(unverified), List.of(verified), List.of(unverified, verified))) {
            Owner owner = new Owner(LANDLORD, holdings, true);

            assertEquals(List.of(), EligibilityPolicy.reasonGroups("U1", usable(unit("U1")), owner),
                    holdings.toString());
        }
    }

    /** OW-1 (US-1 AC-2, brokerage-agreement BR-4): an account that is no staff account, whether it can sign in or not. */
    @Test
    void reasonGroups_accountNoStaff_noOwnerGroup() {
        assertEquals(List.of(), groupsOf(new Owner(LANDLORD, List.of(ownerRow(LANDLORD)), true)));
    }

    /** OW-2 (brokerage-agreement BR-3(d), E-11): a staff account, an unknown one and one auth left out look the same here. */
    @Test
    void reasonGroups_accountStaffOrUnknown_owner() {
        assertEquals(List.of(OWNER), groupsOf(new Owner(LANDLORD, List.of(ownerRow(LANDLORD)), false)));
    }

    /** OW-3 (brokerage-agreement BR-4): a landlord record is no account, so no answer about an account is needed. */
    @Test
    void reasonGroups_recordAloneOnTheHome_noOwnerGroup() {
        assertEquals(List.of(), groupsOf(new Owner(RECORD, List.of(ownerRow(RECORD)), false)));
        assertEquals(List.of(), groupsOf(new Owner(RECORD, List.of(new Holding(RECORD, "OWNER", "VERIFIED")), false)));
    }

    /** OW-4 (brokerage-agreement BR-4, E-5): an owner nobody knows stops the home, two unknown ones included. */
    @Test
    void reasonGroups_noOwnerNoRowOrUnknown_owner() {
        assertEquals(List.of(OWNER), groupsOf(new Owner(null, List.of(ownerRow(RECORD)), true)), "no owner");
        assertEquals(List.of(OWNER), groupsOf(new Owner(RECORD, List.of(), true)), "no row");
        assertEquals(List.of(OWNER), groupsOf(new Owner(RECORD, List.of(ownerRow(null)), true)), "a row of nobody known");
        assertEquals(List.of(OWNER), groupsOf(new Owner(null, List.of(ownerRow(null)), true)), "two unknown owners");
    }

    /** OW-5 (brokerage-agreement BR-3(e), BR-4): an account and a record with one id string are two landlords. */
    @Test
    void reasonGroups_sameIdAnotherType_owner() {
        OwnerRef recordOfTheSameId = OwnerRef.party(LANDLORD.id());

        assertAll(
                () -> assertEquals(List.of(OWNER), groupsOf(new Owner(LANDLORD, List.of(ownerRow(recordOfTheSameId)), true)),
                        "the row of a record on an account's home"),
                () -> assertEquals(List.of(OWNER), groupsOf(new Owner(recordOfTheSameId, List.of(ownerRow(LANDLORD)), true)),
                        "the row of an account on a record's home"));
    }

    /** OW-6 (brokerage-agreement BR-4, E-5): the record must hold the home alone, its row neither rejected nor another's. */
    @Test
    void reasonGroups_recordsHomeWithAnotherHolding_owner() {
        for (Holding another : List.of(ownerRow(OwnerRef.party("P-OTHER")), new Holding(LANDLORD, "CO_OWNER", "UNVERIFIED"),
                new Holding(LANDLORD, "AUTHORIZED_REPRESENTATIVE", "UNVERIFIED"),
                new Holding(RECORD, "OWNER", "REJECTED"))) {
            Owner owner = new Owner(RECORD, List.of(ownerRow(RECORD), another), true);

            assertEquals(List.of(OWNER), groupsOf(owner), another.relation() + " " + another.verification());
        }
    }

    @Test
    void reasonGroups_everyGroup_inDeclarationOrderOnce() {
        Basis basis = new Basis("SUSPENDED",
                List.of(unit("U1", "UNIT_STOP", "PROPERTY_STOP", "RESTRICTED", "NEW_REASON")));
        Owner failing = new Owner(LANDLORD, List.of(), true);

        assertEquals(List.of(BASIS, PROPERTY, UNIT, OWNER), EligibilityPolicy.reasonGroups("U1", basis, failing));
    }

    @Test
    void assignedSale_assigneeWithSaleRole_true() {
        assertTrue(EligibilityPolicy.assignedSale("S", "S", Set.of("ROLE_SALE")));
        assertTrue(EligibilityPolicy.assignedSale("S", "S", Set.of("ROLE_SALE_LEADER", "ROLE_SALES_MANAGER")));
    }

    @Test
    void assignedSale_otherwise_false() {
        assertFalse(EligibilityPolicy.assignedSale(null, "S", Set.of("ROLE_SALE")));
        assertFalse(EligibilityPolicy.assignedSale("S", "M", Set.of("ROLE_SALE")));
        assertFalse(EligibilityPolicy.assignedSale("S", "S", Set.of("ROLE_SALES_MANAGER", "ROLE_ADMIN")));
    }

    /** The groups of a unit whose basis stops nothing, so only this owner can. */
    private static List<ReasonGroup> groupsOf(Owner owner) {
        return EligibilityPolicy.reasonGroups("U1", usable(unit("U1")), owner);
    }

    private static Holding ownerRow(OwnerRef ownerOrNull) {
        return new Holding(ownerOrNull, "OWNER", "UNVERIFIED");
    }

    private static Basis usable(BasisUnit... units) {
        return new Basis("USABLE", List.of(units));
    }

    private static BasisUnit unit(String unitId, String... reasons) {
        return new BasisUnit(unitId, List.of(reasons));
    }
}
