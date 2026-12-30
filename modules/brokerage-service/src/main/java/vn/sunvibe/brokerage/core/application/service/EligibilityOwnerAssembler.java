package vn.sunvibe.brokerage.core.application.service;

import vn.sunvibe.brokerage.core.application.shared.external.account.OwnerAccountPort;
import vn.sunvibe.brokerage.core.application.shared.external.property.IntakeBasisFacts;
import vn.sunvibe.brokerage.core.application.shared.external.property.OwnerIdentityFacts;
import vn.sunvibe.brokerage.core.application.shared.external.property.PropertyOwnerFacts;
import vn.sunvibe.brokerage.core.domain.model.owner.OwnerRef;
import vn.sunvibe.brokerage.core.domain.policy.eligibility.EligibilityPolicy;

import java.util.List;
import java.util.Set;

/**
 * The owner that {@link EligibilityPolicy} judges (brokerage-agreement BR-4), from the facts of property-service and
 * auth-service. The check of one basis and the answer of a set both build it here, so they judge one home alike
 * (E05-S12 spec S12-D5). Whether an account is a staff account is asked about an account only: auth-service knows no
 * landlord record, and property-service judged the record inside the readiness.
 */
final class EligibilityOwnerAssembler {

    private EligibilityOwnerAssembler() {
    }

    /** The owner of the basis's property; at most one read of the port, and none for a landlord record or no owner. */
    static EligibilityPolicy.Owner ofBasis(IntakeBasisFacts basis, OwnerAccountPort accounts) {
        OwnerRef landlord = refOrNull(basis.ownerOrNull());
        String userId = landlord == null ? null : landlord.userIdOrNull();
        return new EligibilityPolicy.Owner(landlord, holdings(basis.holdings()),
                userId != null && accounts.nonStaffAccount(userId));
    }

    /**
     * The owner of a property of a set.
     *
     * @param propertyOrNull   the facts of read 1b; null when property-service does not know the property
     * @param nonStaffAccounts the ids auth-service answered for the accounts of the set
     */
    static EligibilityPolicy.Owner ofProperty(PropertyOwnerFacts propertyOrNull, Set<String> nonStaffAccounts) {
        if (propertyOrNull == null) {
            return new EligibilityPolicy.Owner(null, List.of(), false);
        }
        OwnerRef landlord = refOrNull(propertyOrNull.ownerOrNull());
        String userId = landlord == null ? null : landlord.userIdOrNull();
        return new EligibilityPolicy.Owner(landlord, holdings(propertyOrNull.holdings()),
                userId != null && nonStaffAccounts.contains(userId));
    }

    /** The landlord these facts name; null for no facts, a missing part or a type this server does not know. */
    static OwnerRef refOrNull(OwnerIdentityFacts factsOrNull) {
        return factsOrNull == null ? null : OwnerRef.ofCodeOrNull(factsOrNull.type(), factsOrNull.id());
    }

    private static List<EligibilityPolicy.Holding> holdings(List<IntakeBasisFacts.Holding> holdings) {
        return holdings.stream().map(holding -> new EligibilityPolicy.Holding(refOrNull(holding.ownerOrNull()),
                holding.relation(), holding.verification())).toList();
    }
}
