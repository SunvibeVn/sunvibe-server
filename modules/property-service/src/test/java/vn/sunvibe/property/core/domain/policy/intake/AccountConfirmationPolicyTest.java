package vn.sunvibe.property.core.domain.policy.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationAnswer;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperRefusalReason;
import vn.sunvibe.property.core.domain.policy.intake.AccountConfirmationPolicy.Say;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.A;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.B;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.U;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.V;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.accepted;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.account;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.at;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.cancelled;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.checked;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.doubt;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.no;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.refused;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.started;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.waiting;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.yes;

/** Which accounts still have a say on a lead that went to paper (property-create paper-owner spec 4.7, PL-49). */
class AccountConfirmationPolicyTest {

    /** Every yes of these tests, unless a test says so: the call at minute 50, stored at minute 51. */
    private static final int CALL = 50;
    private static final int STORED = 51;

    // ==================== who has a say ====================

    @Test
    void say_eachCase() {
        OwnerProof paper = waiting("p1", A, 20);

        assertEquals(Say.NONE, say(List.of(account("u1", U, 1)), List.of()), "no evidence on paper");
        assertEquals(Say.NONE, say(List.of(paper, account("v1", V, 1)), List.of()), "never confirmed here");
        assertEquals(Say.HAS, say(List.of(paper, account("u1", U, 1)), List.of()), "confirmed");
        assertEquals(Say.HAS, say(List.of(paper, started(account("u1", U, 1), 5)), List.of()), "a check that was only started");
        assertEquals(Say.NONE, say(List.of(paper, refused(account("u1", U, 1), 5)), List.of()), "refused last");
        assertEquals(Say.NONE, say(List.of(paper, refused(account("u1", U, 1), 5), account("u2", U, 9)), List.of()),
                "a refusal is about the account, so it holds for the confirmation after it");
        assertEquals(Say.HAS, say(List.of(paper, refused(account("u1", U, 1), 5), checked(account("u2", U, 9), 12)), List.of()),
                "checked after a refusal");
        assertEquals(Say.NONE, say(List.of(paper, checked(account("u1", U, 1), 5), refused(account("u2", U, 9), 12)), List.of()),
                "refused after a check");

        List<OldConfirmationAnswer> yes = List.of(yes(1, "p1", CALL, STORED));
        assertEquals(Say.ENDED, say(List.of(paper, account("u1", U, 1)), yes), "a yes that holds");
        assertEquals(Say.ENDED, say(List.of(paper, checked(account("u1", U, 1), 5)), yes), "checked, and a yes that holds");
        assertEquals(Say.NONE, say(List.of(paper, refused(account("u1", U, 1), 5)), yes), "a refusal goes before the yes");
        assertEquals(Say.HAS, say(List.of(paper, account("u1", U, 1), account("u2", U, STORED + 1)), yes), "confirmed again");
        assertEquals(Say.ENDED, say(List.of(paper, account("u1", U, STORED)), yes), "at the same instant");
        assertEquals(Say.HAS, say(List.of(paper, account("u1", U, 1)), List.of(yes(1, "p1", CALL, STORED), no(2, "p1", 60, 61))),
                "a yes that holds no more");
    }

    @Test
    void anyHasSay_oneAccountIsEnough() {
        OwnerProof paper = waiting("p1", A, 20);
        List<OldConfirmationAnswer> yes = List.of(yes(1, "p1", CALL, STORED));

        assertFalse(AccountConfirmationPolicy.anyHasSay(List.of(paper), List.of()), "nobody ever confirmed");
        assertTrue(AccountConfirmationPolicy.anyHasSay(List.of(paper, refused(account("v1", V, 1), 5), account("u1", U, 2)),
                List.of()));
        assertFalse(AccountConfirmationPolicy.anyHasSay(List.of(paper, account("v1", V, 1), account("u1", U, 2)), yes),
                "one yes is for all of them");
        assertTrue(AccountConfirmationPolicy.anyHasSay(List.of(paper, account("v1", V, 1), account("u1", U, STORED + 1)), yes),
                "but not for one that confirmed after it");
    }

    @Test
    void managerChecked_eachCase() {
        OwnerProof paper = waiting("p1", A, 20);

        assertFalse(AccountConfirmationPolicy.managerChecked(List.of(paper, account("u1", U, 1))));
        assertFalse(AccountConfirmationPolicy.managerChecked(List.of(paper, started(account("u1", U, 1), 5))));
        assertFalse(AccountConfirmationPolicy.managerChecked(List.of(checked(account("u1", U, 1), 5))), "no evidence on paper");
        assertTrue(AccountConfirmationPolicy.managerChecked(List.of(paper, account("v1", V, 1), checked(account("u1", U, 1), 5))));
        assertTrue(AccountConfirmationPolicy.managerChecked(List.of(paper, checked(account("u1", U, 1), 5), account("u2", U, 9))),
                "confirmed again after the check");
        assertFalse(AccountConfirmationPolicy.managerChecked(List.of(paper, checked(account("u1", U, 1), 5),
                refused(account("u2", U, 9), 12))), "refused last");
        assertTrue(AccountConfirmationPolicy.managerChecked(List.of(paper, refused(account("u1", U, 1), 5),
                checked(account("u2", U, 9), 12))), "checked after a refusal");
    }

    // ==================== which yes holds ====================

    @Test
    void holds_eachStateOfTheEvidence() {
        assertTrue(holds(waiting("p1", A, 20)), "waits");
        assertTrue(holds(accepted("p1", A, 20, 30)), "accepted");
        OwnerProof withdrawn = accepted("p1", A, 20, 30);
        withdrawn.withdraw(at(60));
        assertTrue(holds(withdrawn), "accepted, then withdrawn");
        OwnerProof corrected = accepted("p1", A, 20, 30);
        corrected.corrected(at(60));
        assertTrue(holds(corrected, waiting("p2", A, 60)), "accepted, then corrected");
        OwnerProof voided = accepted("p1", A, 20, 30);
        voided.voidNow(at(60));
        assertTrue(holds(voided), "accepted, then a new survey");

        for (PaperRefusalReason reason : PaperRefusalReason.values()) {
            assertFalse(holds(refused("p1", A, 20, 60, reason)), "refused: " + reason);
            assertFalse(holds(accepted("p0", A, 10, 15), refused("p1", A, 20, 60, reason)), "an older acceptance: " + reason);
            assertFalse(holds(refused("p1", A, 20, 60, reason), accepted("p2", A, 61, 62)), "a later acceptance: " + reason);
        }
        assertFalse(holds(cancelled("p1", A, 20, 30, 60)), "cancelled");
        assertFalse(holds(cancelled("p1", A, 20, 30, 60), accepted("p2", A, 61, 62)), "cancelled, and accepted again");

        OwnerProof replaced = waiting("p1", A, 20);
        replaced.voidNow(at(60));
        assertFalse(holds(replaced), "voided before anybody accepted it");
        assertFalse(holds(replaced, accepted("p2", A, 60, 61)), "replaced, and the new evidence accepted");
        OwnerProof stopped = waiting("p1", A, 20);
        stopped.withdraw(at(60));
        assertFalse(holds(stopped), "withdrawn before anybody accepted it");
        assertFalse(holds(waiting("p2", A, 20)), "evidence that is not there");
    }

    @Test
    void holds_otherEvidenceOfTheLead() {
        for (PaperRefusalReason reason : PaperRefusalReason.values()) {
            boolean person = reason == PaperRefusalReason.OTHER_PERSON || reason == PaperRefusalReason.LANDLORD_DENIED;
            assertEquals(!person, holds(accepted("p1", A, 20, 30), refused("p2", A, 55, 60, reason)), "after the call: " + reason);
            assertTrue(holds(accepted("p1", A, 20, 30), refused("p2", A, 40, CALL - 1, reason)), "before the call: " + reason);
            assertTrue(holds(accepted("p1", A, 20, 30), refused("p2", A, 40, CALL, reason)), "at the call: " + reason);
        }
        assertFalse(holds(accepted("p1", A, 20, 30), cancelled("p2", A, 40, 45, 60)), "cancelled after the call");
        assertTrue(holds(accepted("p1", A, 20, 30), cancelled("p2", A, 40, 45, CALL)), "cancelled before it");
    }

    @Test
    void holds_latestEvidenceOfAnotherRecord_sleeps() {
        OwnerProof own = accepted("p1", A, 20, 30);

        assertFalse(holds(own, waiting("p2", B, 60)), "asleep");
        assertFalse(holds(own, accepted("p2", B, 60, 61)), "asleep, whoever was accepted");
        assertTrue(holds(own, accepted("p2", B, 60, 61), waiting("p3", A, 70)), "the first record is the latest again");
        assertTrue(holds(own, waiting("p2", B, 10)), "the other one is older");
        assertFalse(holds(own, waiting("p2", B, 20)), "at the same instant the id decides");
        assertFalse(holds(own, refused("p2", B, 60, 61, PaperRefusalReason.OTHER_PERSON), waiting("p3", A, 70)),
                "refused for the person after the call, so the yes is over and not asleep");
        assertFalse(holds(own, cancelled("p2", B, 60, 61, 62), waiting("p3", A, 70)), "cancelled after the call");
        assertTrue(holds(own, refused("p2", B, 60, 61, PaperRefusalReason.DOCUMENT_MISSING), waiting("p3", A, 70)));
    }

    @Test
    void holds_yesNoAndDoubtInOrder() {
        List<OwnerProof> proofs = List.of(accepted("p1", A, 20, 30), account("u1", U, 1));
        OldConfirmationAnswer first = yes(1, "p1", CALL, STORED);

        assertTrue(AccountConfirmationPolicy.holds(first, proofs, List.of(first)));
        for (OldConfirmationAnswer later : List.of(no(2, "p1", 60, 61), doubt(2, "p1", 61), no(2, "p1", CALL - 5, 61),
                no(2, "p1", CALL, STORED), no(2, "p0", 60, 61))) {
            assertFalse(AccountConfirmationPolicy.holds(first, proofs, List.of(first, later)), "undone by " + later);
            assertFalse(AccountConfirmationPolicy.holds(later, proofs, List.of(first, later)), "no yes: " + later);
            OldConfirmationAnswer second = yes(3, "p1", 70, 71);
            assertTrue(AccountConfirmationPolicy.holds(second, proofs, List.of(first, later, second)), "asked again after " + later);
            assertFalse(AccountConfirmationPolicy.holds(first, proofs, List.of(first, later, second)), "the first stays undone");
        }
        OldConfirmationAnswer before = no(0, "p1", 40, STORED);
        assertTrue(AccountConfirmationPolicy.holds(first, proofs, List.of(before, first)), "a no from before, by its id");
    }

    @Test
    void personDoubtedAt_theLatestOfAll() {
        assertNull(AccountConfirmationPolicy.personDoubtedAtOrNull(List.of(accepted("p1", A, 20, 30),
                refused("p2", A, 40, 45, PaperRefusalReason.DOCUMENT_MISMATCH), refused(account("u1", U, 1), 5))));
        assertEquals(at(48), AccountConfirmationPolicy.personDoubtedAtOrNull(List.of(
                refused("p1", A, 20, 45, PaperRefusalReason.LANDLORD_DENIED), cancelled("p2", B, 46, 47, 48),
                refused("p3", B, 20, 30, PaperRefusalReason.OTHER_PERSON))));
        assertEquals(at(49), AccountConfirmationPolicy.personDoubtedAtOrNull(List.of(
                refused("p1", A, 20, 49, PaperRefusalReason.OTHER_PERSON), cancelled("p2", B, 46, 47, 48))));
    }

    // ==================== fixtures ====================

    private static Say say(List<OwnerProof> proofs, List<OldConfirmationAnswer> answers) {
        return AccountConfirmationPolicy.say(U, proofs, answers);
    }

    /** Whether the yes about "p1" holds beside this evidence. */
    private static boolean holds(OwnerProof... evidence) {
        OldConfirmationAnswer yes = yes(1, "p1", CALL, STORED);
        return AccountConfirmationPolicy.holds(yes, List.of(evidence), List.of(yes));
    }
}
