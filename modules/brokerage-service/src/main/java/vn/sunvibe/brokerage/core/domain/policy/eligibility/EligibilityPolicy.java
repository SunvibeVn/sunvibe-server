package vn.sunvibe.brokerage.core.domain.policy.eligibility;

import vn.sunvibe.brokerage.core.domain.model.eligibility.ReasonGroup;
import vn.sunvibe.brokerage.core.domain.model.owner.OwnerRef;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Whether an agreement could be drafted on one unit now, and which groups of reasons stop it (brokerage-agreement US-1
 * AC-1, AC-2). Each source is reported for itself, with no deduplication across sources: one cause can show in several
 * groups. A value this policy does not know stops the unit (fail-closed).
 */
public final class EligibilityPolicy {

    private static final String USABLE = "USABLE";
    private static final String PROPERTY_STOP = "PROPERTY_STOP";
    private static final String AVAILABILITY_DIFFERS = "AVAILABILITY_DIFFERS";
    private static final String OWNER_RELATION = "OWNER";
    private static final Set<String> ACCEPTED_VERIFICATIONS = Set.of("UNVERIFIED", "VERIFIED");
    private static final Set<String> DRAFTER_ROLES = Set.of("ROLE_SALE", "ROLE_SALE_LEADER");

    private EligibilityPolicy() {
    }

    /**
     * The intake basis of a lead: its latest COMPLETED intake.
     *
     * @param state the readiness state of that intake (USABLE, SUSPENDED, ENDED); any other value, null included, is
     *              not usable
     * @param units the units the intake maps, each with its readiness reasons
     */
    public record Basis(String state, List<BasisUnit> units) {

        public Basis {
            units = List.copyOf(units);
        }
    }

    /** One unit the basis maps, with the reasons of its readiness. */
    public record BasisUnit(String unitId, List<String> reasons) {

        public BasisUnit {
            reasons = List.copyOf(reasons);
        }
    }

    /**
     * The owner facts of the basis's property.
     *
     * @param ownerOrNull     the property's owner, an account or a landlord record; null when it is not known
     * @param holdings        every ownership row of the property valid today, any relation and verification
     * @param nonStaffAccount the owner is an account that exists and holds no staff role, whether it can sign in or not;
     *                        false for a landlord record, which nobody asks about and which is not judged by it
     */
    public record Owner(OwnerRef ownerOrNull, List<Holding> holdings, boolean nonStaffAccount) {

        public Owner {
            holdings = List.copyOf(holdings);
        }

        /** brokerage-agreement BR-17: whom it names stays out of the text. */
        @Override
        public String toString() {
            return "Owner[holdings=" + holdings.size() + ", nonStaffAccount=" + nonStaffAccount + "]";
        }
    }

    /** One ownership row valid today, its values as stored; the owner it names is null when it is not known. */
    public record Holding(OwnerRef ownerOrNull, String relation, String verification) {

        /** brokerage-agreement BR-17: whom the row names stays out of the text. */
        @Override
        public String toString() {
            return "Holding[hidden]";
        }
    }

    /** The reason groups of the unit, each at most once, in the order of {@link ReasonGroup}; empty when eligible. */
    public static List<ReasonGroup> reasonGroups(String unitId, Basis basis, Owner owner) {
        Set<ReasonGroup> groups = EnumSet.noneOf(ReasonGroup.class);
        BasisUnit unit = basis.units().stream().filter(candidate -> candidate.unitId().equals(unitId)).findFirst()
                .orElse(null);
        // brokerage-agreement BR-2: an agreement rests on a usable intake result mapped to the unit.
        if (!USABLE.equals(basis.state()) || unit == null) {
            groups.add(ReasonGroup.BASIS);
        }
        if (unit != null) {
            for (String reason : unit.reasons()) {
                // brokerage-agreement BR-3: a whole-asset stop is PROPERTY; availability, AVAILABILITY_DIFFERS
                // included, stops nothing (D9-18); this lead's unit suspension, another lead's unit stop and any
                // reason this policy does not know stop the unit.
                if (PROPERTY_STOP.equals(reason)) {
                    groups.add(ReasonGroup.PROPERTY);
                } else if (!AVAILABILITY_DIFFERS.equals(reason)) {
                    groups.add(ReasonGroup.UNIT);
                }
            }
        }
        if (!ownerPasses(owner)) {
            groups.add(ReasonGroup.OWNER);
        }
        return List.copyOf(groups);
    }

    /**
     * Whether the viewer is the one who drafts on this lead (brokerage-agreement BR-16): the lead's current assignee,
     * holding SALE or SALE_LEADER.
     */
    public static boolean assignedSale(String assigneeOrNull, String viewerUserId, Set<String> expandedAuthorities) {
        return assigneeOrNull != null && assigneeOrNull.equals(viewerUserId)
                && expandedAuthorities.stream().anyMatch(DRAFTER_ROLES::contains);
    }

    /**
     * brokerage-agreement BR-4: the landlord is the property's one owner, who also holds the current OWNER relation,
     * UNVERIFIED accepted. Every row valid today must be an OWNER row of that same owner, by type and id, with an accepted
     * verification, and there is at least one; a co-owner, a representative, another owner's row, a rejected row or an
     * unknown value stops it. An account must also hold no staff role (BR-3(d)); a landlord record has none to ask about:
     * whether it is in use is judged with the home, whose stop arrives in the reasons of the unit or the state of the basis.
     */
    private static boolean ownerPasses(Owner owner) {
        OwnerRef landlord = owner.ownerOrNull();
        if (landlord == null || owner.holdings().isEmpty()) {
            return false;
        }
        if (landlord.userIdOrNull() != null && !owner.nonStaffAccount()) {
            return false;
        }
        return owner.holdings().stream().allMatch(holding -> OwnerRef.same(landlord, holding.ownerOrNull())
                && OWNER_RELATION.equals(holding.relation())
                && holding.verification() != null && ACCEPTED_VERIFICATIONS.contains(holding.verification()));
    }
}
