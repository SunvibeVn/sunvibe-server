package vn.sunvibe.brokerage.core.application.shared.external.property;

import org.junit.jupiter.api.Test;
import vn.sunvibe.brokerage.core.domain.model.owner.OwnerRef;
import vn.sunvibe.brokerage.core.domain.policy.advertising.AdvertisingRightPolicy;
import vn.sunvibe.brokerage.core.domain.policy.eligibility.EligibilityPolicy;
import vn.sunvibe.brokerage.core.domain.repository.AgreementHistoryRow;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** brokerage-agreement BR-17: the text of the owner facts names no owner and no holding (E05-S6b spec SR-9). */
class OwnerFactsTextTest {

    private static final String DECLARED = "01JDECLARED";
    private static final String HOLDER = "01JHOLDER";

    @Test
    void ownerFacts_toString_withoutUserIds() {
        OwnerIdentityFacts declared = new OwnerIdentityFacts("USER", DECLARED);
        IntakeBasisFacts.Holding holding = new IntakeBasisFacts.Holding(new OwnerIdentityFacts("USER", HOLDER), "OWNER",
                "VERIFIED");
        EligibilityPolicy.Holding policyHolding = new EligibilityPolicy.Holding(OwnerRef.user(HOLDER), "OWNER", "VERIFIED");
        EligibilityPolicy.Owner owner = new EligibilityPolicy.Owner(OwnerRef.user(DECLARED), List.of(policyHolding), true);
        EligibilityPolicy.Basis basis = new EligibilityPolicy.Basis("USABLE", List.of());

        for (Object facts : List.of(holding, policyHolding, owner,
                new IntakeBasisFacts("01JINTAKE", "01JPROPERTY", "USABLE", List.of(), declared, List.of(holding)),
                new PropertyOwnerFacts("01JPROPERTY", declared, List.of(holding)),
                new AdvertisingRightPolicy.ConditionFacts(basis, owner, OwnerRef.user(DECLARED)),
                new AgreementHistoryRow("OWNER_CONFIRMED", 1, DECLARED, Instant.EPOCH))) {
            String text = facts.toString();
            assertFalse(text.contains(DECLARED), text);
            assertFalse(text.contains(HOLDER), text);
        }
    }

    /** brokerage-agreement BR-17: a landlord's text says what kind of landlord it is and never which one. */
    @Test
    void ownerIdentity_toString_typeOnly() {
        assertEquals("OwnerIdentityFacts[USER]", new OwnerIdentityFacts("USER", DECLARED).toString());
        assertEquals("OwnerIdentityFacts[PARTY]", new OwnerIdentityFacts("PARTY", HOLDER).toString());
    }
}
