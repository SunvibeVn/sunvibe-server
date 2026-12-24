package vn.sunvibe.property.core.domain.policy.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.intake.OwnerPath;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.policy.intake.OwnerPathPolicy.PathFacts;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which path an intake is on (property-create paper-owner spec 4.8): one case for each line, with the switch on and off. */
class OwnerPathPolicyTest {

    private static final OwnerRef USER = OwnerRef.user("01USER0000000000000000000A");
    private static final OwnerRef RECORD = OwnerRef.party("01PARTY000000000000000000A");
    private static final Optional<OwnerPath> ACCOUNT = Optional.of(OwnerPath.ACCOUNT);
    private static final Optional<OwnerPath> PAPER = Optional.of(OwnerPath.PAPER);

    private static PathFacts completed(OwnerRef homeOwner, boolean switchOn) {
        return new PathFacts(true, homeOwner, false, true, homeOwner, false, switchOn);
    }

    private static PathFacts open(boolean paperProof, boolean accountWork, boolean switchOn) {
        return new PathFacts(false, null, paperProof, false, null, accountWork, switchOn);
    }

    private static PathFacts openWithResult(OwnerRef resultOwner, boolean paperProof, boolean accountWork, boolean switchOn) {
        return new PathFacts(false, null, paperProof, true, resultOwner, accountWork, switchOn);
    }

    @Test
    void of_completedRow_followsItsHome() {
        for (boolean on : new boolean[]{true, false}) {
            assertEquals(ACCOUNT, OwnerPathPolicy.of(completed(USER, on)));
            assertEquals(PAPER, OwnerPathPolicy.of(completed(RECORD, on)));
            assertEquals(ACCOUNT, OwnerPathPolicy.of(new PathFacts(true, USER, true, true, USER, true, on)),
                    "evidence on a completed row changes no owner");
        }
    }

    @Test
    void of_paperProof_isPaper() {
        for (boolean on : new boolean[]{true, false}) {
            assertEquals(PAPER, OwnerPathPolicy.of(open(true, false, on)));
            assertEquals(PAPER, OwnerPathPolicy.of(open(true, true, on)), "after an account's request too");
            assertEquals(PAPER, OwnerPathPolicy.of(openWithResult(USER, true, false, on)), "line 1 comes first");
        }
    }

    @Test
    void of_result_followsItsHome() {
        for (boolean on : new boolean[]{true, false}) {
            assertEquals(ACCOUNT, OwnerPathPolicy.of(openWithResult(USER, false, false, on)));
            assertEquals(PAPER, OwnerPathPolicy.of(openWithResult(RECORD, false, false, on)));
            assertEquals(PAPER, OwnerPathPolicy.of(openWithResult(RECORD, false, true, on)), "line 2 comes before line 3");
        }
    }

    @Test
    void of_accountWork_isAccount() {
        assertEquals(ACCOUNT, OwnerPathPolicy.of(open(false, true, true)));
        assertEquals(ACCOUNT, OwnerPathPolicy.of(open(false, true, false)));
    }

    @Test
    void of_nothing_followsTheSwitch() {
        assertEquals(PAPER, OwnerPathPolicy.of(open(false, false, true)));
        assertEquals(ACCOUNT, OwnerPathPolicy.of(open(false, false, false)));
    }

    @Test
    void of_unknownOwner_isEmpty() {
        for (boolean on : new boolean[]{true, false}) {
            assertEquals(Optional.empty(), OwnerPathPolicy.of(completed(null, on)));
            assertEquals(Optional.empty(), OwnerPathPolicy.of(openWithResult(null, false, true, on)));
            assertFalse(OwnerPathPolicy.takesEvidence(completed(null, on)));
            assertFalse(OwnerPathPolicy.takesEvidence(openWithResult(null, false, true, on)));
        }
    }

    @Test
    void takesEvidence_accountWorkOnly_movesOnce() {
        assertTrue(OwnerPathPolicy.takesEvidence(open(false, true, true)));
        assertEquals(PAPER, OwnerPathPolicy.of(open(true, true, true)), "and then it stays on paper");
        assertTrue(OwnerPathPolicy.takesEvidence(open(true, true, true)), "where evidence may be recorded again");
        assertTrue(OwnerPathPolicy.takesEvidence(open(false, false, true)));
        assertTrue(OwnerPathPolicy.takesEvidence(completed(RECORD, true)));
        assertTrue(OwnerPathPolicy.takesEvidence(openWithResult(RECORD, false, false, true)));
    }

    @Test
    void takesEvidence_switchOff_never() {
        assertFalse(OwnerPathPolicy.takesEvidence(open(false, false, false)));
        assertFalse(OwnerPathPolicy.takesEvidence(open(false, true, false)));
        assertFalse(OwnerPathPolicy.takesEvidence(open(true, false, false)));
        assertFalse(OwnerPathPolicy.takesEvidence(completed(RECORD, false)));
        assertFalse(OwnerPathPolicy.takesEvidence(openWithResult(RECORD, true, false, false)));
    }

    @Test
    void takesEvidence_userOwnedResult_never() {
        for (boolean on : new boolean[]{true, false}) {
            assertFalse(OwnerPathPolicy.takesEvidence(completed(USER, on)));
            assertFalse(OwnerPathPolicy.takesEvidence(openWithResult(USER, false, false, on)));
            assertFalse(OwnerPathPolicy.takesEvidence(openWithResult(USER, false, true, on)),
                    "own account work moves only an intake without a result");
        }
    }
}
