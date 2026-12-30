package vn.sunvibe.brokerage.core.application.service;

import org.junit.jupiter.api.Test;
import vn.sunvibe.brokerage.core.application.shared.external.property.IntakeBasisFacts;
import vn.sunvibe.brokerage.core.application.shared.external.property.OwnerIdentityFacts;
import vn.sunvibe.brokerage.core.application.shared.external.property.PropertyOwnerFacts;
import vn.sunvibe.brokerage.core.domain.model.owner.OwnerRef;
import vn.sunvibe.brokerage.core.domain.policy.eligibility.EligibilityPolicy;
import vn.sunvibe.brokerage.core.testsupport.RecordingOwnerAccountPort;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The policy's owner from the facts of property and auth, for one basis and for a property of a set (brokerage-agreement
 * BR-4; E05-S12 spec S12-D5; OW-1 to OW-4).
 */
class EligibilityOwnerAssemblerTest {

    private static final OwnerIdentityFacts ACCOUNT = new OwnerIdentityFacts("USER", "O");
    private static final OwnerIdentityFacts RECORD = new OwnerIdentityFacts("PARTY", "R");
    private static final OwnerIdentityFacts UNKNOWN_TYPE = new OwnerIdentityFacts("COMPANY", "O");

    private final List<String> calls = new ArrayList<>();
    private final RecordingOwnerAccountPort accounts = new RecordingOwnerAccountPort(calls).cannotSignIn("O");

    @Test
    void ofBasis_account_askedOnceAnswerKept() {
        EligibilityPolicy.Owner owner = EligibilityOwnerAssembler.ofBasis(basis(ACCOUNT), accounts);

        assertEquals(new EligibilityPolicy.Owner(OwnerRef.user("O"),
                List.of(new EligibilityPolicy.Holding(OwnerRef.user("O"), "OWNER", "VERIFIED"),
                        new EligibilityPolicy.Holding(OwnerRef.party("R"), "CO_OWNER", "UNVERIFIED")), true), owner);
        assertTrue(owner.nonStaffAccount());
        assertEquals(List.of("account O"), calls);

        accounts.answer("O", false);
        assertFalse(EligibilityOwnerAssembler.ofBasis(basis(ACCOUNT), accounts).nonStaffAccount());
        assertEquals(List.of("account O", "account O"), calls);
    }

    /** OW-3, S12-D2: auth knows accounts only, so nobody asks it about a record or an owner that is not known. */
    @Test
    void ofBasis_recordOrUnknown_noAccountAsked() {
        assertOwner(OwnerRef.party("R"), EligibilityOwnerAssembler.ofBasis(basis(RECORD), accounts));
        assertOwner(null, EligibilityOwnerAssembler.ofBasis(basis(null), accounts));
        assertOwner(null, EligibilityOwnerAssembler.ofBasis(basis(UNKNOWN_TYPE), accounts));

        assertEquals(List.of(), calls);
    }

    @Test
    void ofProperty_account_flagFromTheSet() {
        PropertyOwnerFacts property = new PropertyOwnerFacts("P1", ACCOUNT, holdings(ACCOUNT));

        assertEquals(new EligibilityPolicy.Owner(OwnerRef.user("O"),
                List.of(new EligibilityPolicy.Holding(OwnerRef.user("O"), "OWNER", "VERIFIED"),
                        new EligibilityPolicy.Holding(OwnerRef.party("R"), "CO_OWNER", "UNVERIFIED")), true),
                EligibilityOwnerAssembler.ofProperty(property, Set.of("O", "X")));
        assertFalse(EligibilityOwnerAssembler.ofProperty(property, Set.of("X")).nonStaffAccount(), "left out by auth");
    }

    /** The set names accounts, so an id of a record that stands in it says nothing about the record. */
    @Test
    void ofProperty_recordOrNoFacts_flagFalse() {
        Set<String> accountsOfBothIds = Set.of("O", "R");

        assertOwner(OwnerRef.party("R"), EligibilityOwnerAssembler.ofProperty(
                new PropertyOwnerFacts("P1", RECORD, holdings(RECORD)), accountsOfBothIds));
        assertOwner(null, EligibilityOwnerAssembler.ofProperty(
                new PropertyOwnerFacts("P1", null, holdings(null)), accountsOfBothIds));
        EligibilityPolicy.Owner noFacts = EligibilityOwnerAssembler.ofProperty(null, accountsOfBothIds);
        assertOwner(null, noFacts);
        assertEquals(List.of(), noFacts.holdings());
    }

    /** OW-4: what is not known stays unknown and is never read as an account. */
    @Test
    void refOrNull_missingPartOrUnknownType_null() {
        assertNull(EligibilityOwnerAssembler.refOrNull(null), "no facts");
        assertNull(EligibilityOwnerAssembler.refOrNull(new OwnerIdentityFacts(null, "O")), "no type");
        assertNull(EligibilityOwnerAssembler.refOrNull(new OwnerIdentityFacts("USER", null)), "no id");
        assertNull(EligibilityOwnerAssembler.refOrNull(UNKNOWN_TYPE), "an unknown type");
        assertEquals(OwnerRef.user("O"), EligibilityOwnerAssembler.refOrNull(ACCOUNT));
        assertEquals(OwnerRef.party("R"), EligibilityOwnerAssembler.refOrNull(RECORD));
    }

    private static void assertOwner(OwnerRef expectedOrNull, EligibilityPolicy.Owner owner) {
        assertEquals(expectedOrNull, owner.ownerOrNull());
        assertFalse(owner.nonStaffAccount(), "no account, so no answer about one");
    }

    private static IntakeBasisFacts basis(OwnerIdentityFacts ownerOrNull) {
        return new IntakeBasisFacts("I1", "P1", "USABLE", List.of(), ownerOrNull, holdings(ownerOrNull));
    }

    private static List<IntakeBasisFacts.Holding> holdings(OwnerIdentityFacts ownerOrNull) {
        return List.of(new IntakeBasisFacts.Holding(ownerOrNull, "OWNER", "VERIFIED"),
                new IntakeBasisFacts.Holding(RECORD, "CO_OWNER", "UNVERIFIED"));
    }
}
