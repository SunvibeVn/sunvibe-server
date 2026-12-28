package vn.sunvibe.property.core.domain.policy.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.CaseSignal;
import vn.sunvibe.property.core.domain.model.intake.CaseStatus;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.OwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.policy.intake.CaseOwnerAnswerPolicy.Rule;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.CaseFacts;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.Side;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What an answer about two owners means (property-create paper-owner spec 4.10, PL-35 to PL-37), one waiting intake at a time. */
class CaseOwnerAnswerPolicyTest {

    private static final String ME = "01INTAKEME";
    private static final String WINNER = "01WINNER";
    /** Landlord records the evidence of the waiting intake names. */
    private static final OwnerRef A = OwnerRef.party("01RECORDA");
    private static final OwnerRef B = OwnerRef.party("01RECORDB");
    /** Landlord records on the other side of a pair. */
    private static final OwnerRef R = OwnerRef.party("01RECORDR");
    private static final OwnerRef Q = OwnerRef.party("01RECORDQ");
    private static final OwnerRef U = OwnerRef.user("01USERU");
    private static final OwnerRef V = OwnerRef.user("01USERV");
    /** Every decision of these cases, unless a test says so, is made at minute 10. */
    private static final Instant DECIDED = at(10);

    // ==================== the pair ====================

    @Test
    void holds_eachPair() {
        List<OwnerProof> proofs = List.of(paper("p1", A, 1, null));

        assertTrue(CaseOwnerAnswerPolicy.holds(home("c1", R, proofs)));
        assertTrue(CaseOwnerAnswerPolicy.holds(home("c1", null, proofs)), "a home whose owner is not known is still a home");
        assertTrue(CaseOwnerAnswerPolicy.holds(completedWinner("c1", R, proofs)));
        assertTrue(CaseOwnerAnswerPolicy.holds(openWinner("c1", R, true, proofs)));
        assertFalse(CaseOwnerAnswerPolicy.holds(openWinner("c1", null, false, proofs)));
        assertFalse(CaseOwnerAnswerPolicy.holds(facts(ruled("c1", CaseOutcome.DIFFERENT_ASSET), null, R, proofs, true)));
        assertFalse(CaseOwnerAnswerPolicy.holds(facts(undecided("c1"), null, R, proofs, true)));
    }

    // ==================== the home ====================

    @Test
    void home_eachLine() {
        List<OwnerProof> ofA = List.of(paper("p1", A, 1, null));

        assertTrue(disputed(home("c1", U, List.of(account("p1", V, 1, null)))), "line 1");
        assertTrue(disputed(home("c1", U, List.of(account("p1", V, 1, at(11)), paper("p2", A, 12, null)),
                same(1, "c1", "p2", A, U, 13))), "line 1 is for good: no answer about somebody else lifts it");
        assertTrue(disputed(home("c1", U, List.of(account("p1", V, 1, null)), same(1, "c1", "p1", V, U, 13))),
                "line 1 is for good: not even an answer about that account lifts it");
        assertTrue(disputed(home("c1", R, ofA, other(1, "c1", "p1", A, R, 10))), "line 2");
        assertTrue(disputed(home("c1", R, List.of(paper("p1", A, 1, at(20)), paper("p2", R, 21, null)),
                other(1, "c1", "p1", A, R, 10))), "line 2 also when the owners are equal by now");
        assertTrue(disputed(home("c1", R, ofA)), "line 3");
        assertTrue(disputed(home("c1", null, ofA)), "line 3: an owner that is not known equals nobody");
        assertTrue(disputed(home("c1", R, List.of(account("p1", U, 1, null)))), "line 3: an account beside a record");
        assertFalse(disputed(home("c1", R, ofA, same(1, "c1", "p1", A, R, 10))), "line 4");
        assertFalse(disputed(home("c1", R, ofA, other(1, "c1", "p1", A, R, 10), same(2, "c1", "p1", A, R, 11))),
                "line 4: until a later answer");
        assertFalse(disputed(home("c1", R, List.of(paper("p1", R, 1, null)))), "line 4: the owner's own evidence");
        assertFalse(disputed(home("c1", R, List.of())), "line 4: no accepted proof");
        assertFalse(disputed(home("c1", U, ofA, same(1, "c1", "p1", A, U, 10))), "line 4: the home of an account");
    }

    /** Each pair is asked about by itself, also when one record owns both homes. */
    @Test
    void home_answerOfAnotherCase_showsNothing() {
        List<OwnerProof> ofA = List.of(paper("p1", A, 1, null));

        assertFalse(disputed(home("c1", R, ofA, same(1, "c1", "p1", A, R, 10))));
        assertTrue(disputed(home("c2", R, ofA)));
    }

    @Test
    void home_proofDiedBeforeTheDecision_showsNothing() {
        assertFalse(disputed(home("c1", R, List.of(paper("p1", A, 1, at(9))))));
        assertFalse(disputed(home("c1", R, List.of(account("p1", U, 1, at(9))))));
    }

    @Test
    void home_proofDiedAtTheDecision_counts() {
        assertTrue(disputed(home("c1", R, List.of(paper("p1", A, 1, DECIDED)))));
    }

    @Test
    void home_acceptedLater_counts() {
        assertTrue(disputed(home("c1", R, List.of(paper("p1", A, 30, null)))));
        assertTrue(disputed(home("c1", R, List.of(paper("p1", A, 30, at(31))))), "and goes on counting after it dies");
    }

    // ==================== the answer that stands, and that counts ====================

    @Test
    void standing_otherOwnerUnknown_latestStored() {
        CaseOwnerAnswer aboutQ = same(1, "c1", "p1", A, Q, 11);
        CaseOwnerAnswer aboutR = other(2, "c1", "p1", A, R, 12);
        List<OwnerProof> ofA = List.of(paper("p1", A, 1, null));

        assertEquals(Optional.of(aboutR), CaseOwnerAnswerPolicy.standing(home("c1", null, ofA, aboutQ, aboutR), A));
        assertEquals(Optional.of(aboutQ), CaseOwnerAnswerPolicy.standing(home("c1", Q, ofA, aboutQ, aboutR), A));
        assertEquals(Optional.empty(), CaseOwnerAnswerPolicy.standing(home("c1", null, ofA, aboutQ, aboutR), B));
    }

    @Test
    void counting_otherOwnerChanged_no() {
        CaseFacts facts = home("c1", Q, List.of(paper("p1", A, 1, null)), same(1, "c1", "p1", A, R, 11));

        assertEquals(Optional.empty(), CaseOwnerAnswerPolicy.counting(facts, A));
        assertEquals(Optional.empty(), CaseOwnerAnswerPolicy.standing(facts, A));
    }

    @Test
    void counting_otherOwnerUnknown_no() {
        CaseFacts facts = openWinner("c1", null, true, List.of(paper("p1", A, 1, null)), same(1, "c1", "p1", A, R, 11));

        assertEquals(Optional.empty(), CaseOwnerAnswerPolicy.counting(facts, A));
        assertTrue(CaseOwnerAnswerPolicy.standing(facts, A).isPresent(), "it stands, so it can be corrected");
    }

    @Test
    void counting_proofCancelled_no() {
        CaseFacts facts = home("c1", R, List.of(cancelled("p1", A, 1)), same(1, "c1", "p1", A, R, 11));

        assertEquals(Optional.empty(), CaseOwnerAnswerPolicy.counting(facts, A));
        assertEquals(Optional.empty(), CaseOwnerAnswerPolicy.standing(facts, A));
    }

    /** "Same person" about one owner leaves "other person" about an earlier one. */
    @Test
    void counting_latestPerOwner() {
        CaseOwnerAnswer aboutA = other(1, "c1", "p1", A, R, 11);
        CaseOwnerAnswer aboutB = same(2, "c1", "p2", B, R, 13);
        CaseFacts facts = home("c1", R, List.of(paper("p1", A, 1, at(12)), paper("p2", B, 12, null)), aboutA, aboutB);

        assertEquals(Optional.of(aboutA), CaseOwnerAnswerPolicy.counting(facts, A));
        assertEquals(Optional.of(aboutB), CaseOwnerAnswerPolicy.counting(facts, B));
        assertTrue(disputed(facts), "the earlier owner is still another person");
    }

    @Test
    void counting_sameTime_higherId() {
        CaseOwnerAnswer higher = same(8, "c1", "p1", A, R, 11);
        CaseFacts facts = home("c1", R, List.of(paper("p1", A, 1, null)), higher, other(7, "c1", "p1", A, R, 11));

        assertEquals(Optional.of(higher), CaseOwnerAnswerPolicy.counting(facts, A));
    }

    // ==================== the question ====================

    @Test
    void asks_eachPair() {
        assertTrue(CaseOwnerAnswerPolicy.asks(home("c1", R, List.of(paper("p1", A, 1, null)))), "two records");
        assertTrue(CaseOwnerAnswerPolicy.asks(home("c1", U, List.of(paper("p1", A, 1, null)))), "a record beside an account");
        assertTrue(CaseOwnerAnswerPolicy.asks(home("c1", R, List.of(account("p1", U, 1, null)))), "an account beside a record");
        assertFalse(CaseOwnerAnswerPolicy.asks(home("c1", U, List.of(account("p1", V, 1, null)))), "two accounts");
        assertFalse(CaseOwnerAnswerPolicy.asks(home("c1", R, List.of(paper("p1", R, 1, null)))), "equal owners");
        assertFalse(CaseOwnerAnswerPolicy.asks(home("c1", null, List.of(paper("p1", A, 1, null)))), "an owner nobody knows");
        assertFalse(CaseOwnerAnswerPolicy.asks(home("c1", R, List.of())), "nothing was checked");
    }

    // ==================== the answer that binds ====================

    /** Three pairs, an answer in each: the one given first binds, wherever its case stands in the list. */
    @Test
    void binding_firstGivenOfThree() {
        List<OwnerProof> ofA = List.of(paper("p1", A, 1, null));
        OwnerRef third = OwnerRef.party("01RECORDS");
        CaseFacts late = home("c1", R, ofA, same(3, "c1", "p1", A, R, 13));
        CaseFacts first = home("c2", Q, ofA, same(1, "c2", "p1", A, Q, 11));
        CaseFacts middle = home("c3", third, ofA, same(2, "c3", "p1", A, third, 12));

        assertBinds("01RECORDQ", late, first, middle);
        assertBinds("01RECORDS", late, middle);
    }

    @Test
    void binding_firstStopsCounting_nextOne() {
        List<OwnerProof> both = List.of(paper("p1", A, 1, at(20)), paper("p2", B, 21, null));
        CaseFacts next = home("c2", Q, both, same(2, "c2", "p2", B, Q, 23));

        assertBinds("01RECORDR", home("c1", R, both, same(1, "c1", "p1", A, R, 11)), next);
        assertBinds("01RECORDQ", home("c1", R, both, same(1, "c1", "p1", A, R, 11), other(3, "c1", "p1", A, R, 12)), next);
        assertBinds("01RECORDQ", openWinner("c1", null, true, both, same(1, "c1", "p1", A, R, 11)), next);
        assertBinds("01RECORDQ", openWinner("c1", null, false, both, same(1, "c1", "p1", A, R, 11)), next);

        List<OwnerProof> firstCancelled = List.of(cancelled("p1", A, 1), paper("p2", B, 21, null));
        assertBinds("01RECORDQ", home("c1", R, firstCancelled, same(1, "c1", "p1", A, R, 11)),
                home("c2", Q, firstCancelled, same(2, "c2", "p2", B, Q, 23)));
    }

    @Test
    void binding_repeatKeepsItsPlace() {
        List<OwnerProof> proofs = List.of(paper("p1", A, 1, at(11)), paper("p2", A, 15, null));
        CaseFacts second = home("c2", Q, proofs, same(2, "c2", "p1", A, Q, 12));

        assertBinds("01RECORDR", home("c1", R, proofs, same(1, "c1", "p1", A, R, 11), same(3, "c1", "p2", A, R, 16)), second);
        assertBinds("01RECORDQ", home("c1", R, proofs, same(1, "c1", "p1", A, R, 11), other(3, "c1", "p1", A, R, 13),
                same(4, "c1", "p2", A, R, 16)), second);

        // What was said about evidence that never counts has no place to keep
        List<OwnerProof> firstCancelled = List.of(cancelled("p1", A, 1), paper("p2", A, 15, null));
        assertBinds("01RECORDQ", home("c1", R, firstCancelled, same(1, "c1", "p1", A, R, 11), same(3, "c1", "p2", A, R, 16)),
                home("c2", Q, firstCancelled, same(2, "c2", "p2", A, Q, 15)));
    }

    /** With an account on either side nothing can be linked (E-24). */
    @Test
    void binding_accountSide_none() {
        assertBindsNothing(home("c1", U, List.of(paper("p1", A, 1, null)), same(1, "c1", "p1", A, U, 11)));
        assertBindsNothing(home("c1", R, List.of(account("p1", U, 1, null)), same(1, "c1", "p1", U, R, 11)));
        assertBindsNothing(home("c1", R, List.of(paper("p1", A, 1, null)), other(1, "c1", "p1", A, R, 11)));
    }

    @Test
    void binding_openWinner_itsRecord() {
        assertBinds("01RECORDR", openWinner("c1", R, true, List.of(paper("p1", A, 1, at(11))), same(1, "c1", "p1", A, R, 11)));
    }

    /** PL-35: an "other person" elsewhere says that the landlord of this intake is not the one that the evidence named. */
    @Test
    void binding_aboutSomebodyElse_none() {
        // The evidence of R was bound by the first pair and accepted; the second pair then said that R is Q
        for (Instant end : new Instant[]{at(20), at(19), at(18), null}) {
            List<OwnerProof> proofs = List.of(paper("p1", A, 1, at(11)), paper("p2", R, 12, end));
            CaseFacts corrected = home("c1", R, proofs, same(1, "c1", "p1", A, R, 11), other(3, "c1", "p1", A, R, 20));
            CaseFacts second = home("c2", Q, proofs, same(2, "c2", "p2", R, Q, 15));

            assertBindsNothing(corrected, second);
            assertEquals(Set.of(2L), CaseOwnerAnswerPolicy.bindsNothing(List.of(corrected, second)));
        }
    }

    /** The target of such an answer is somebody else too, and so is the target of an answer about evidence of that one. */
    @Test
    void binding_aboutSomebodyElseInAChain_none() {
        OwnerRef third = OwnerRef.party("01RECORDS");
        List<OwnerProof> proofs = List.of(paper("p1", A, 1, at(11)), paper("p2", R, 12, at(15)), paper("p3", Q, 16, at(17)));
        CaseFacts corrected = home("c1", R, proofs, same(1, "c1", "p1", A, R, 11), other(4, "c1", "p1", A, R, 20));
        CaseFacts second = openWinner("c2", null, false, proofs, same(2, "c2", "p2", R, Q, 15));
        CaseFacts last = home("c3", third, proofs, same(3, "c3", "p3", Q, third, 17));

        assertBindsNothing(corrected, second, last);
        assertEquals(Set.of(2L, 3L), CaseOwnerAnswerPolicy.bindsNothing(List.of(last, second, corrected)));
    }

    /** Evidence recorded after the "other person" is evidence of this landlord, whoever it names. */
    @Test
    void binding_evidenceAfterTheOtherPerson_binds() {
        List<OwnerProof> proofs = List.of(paper("p1", A, 1, at(20)), paper("p2", R, 21, null));

        assertBinds("01RECORDQ", home("c1", R, proofs, other(1, "c1", "p1", A, R, 20)),
                home("c2", Q, proofs, same(2, "c2", "p2", R, Q, 22)));

        OwnerRef third = OwnerRef.party("01RECORDS");
        List<OwnerProof> chain = List.of(paper("p1", A, 1, at(11)), paper("p2", R, 12, at(15)), paper("p3", Q, 21, null));
        assertBinds("01RECORDS", home("c1", R, chain, other(1, "c1", "p1", A, R, 20)),
                openWinner("c2", null, false, chain, same(2, "c2", "p2", R, Q, 15)), home("c3", third, chain, same(3, "c3", "p3", Q, third, 22)));
    }

    /** Only an "other person" of another pair says it: in its own pair the next checker had it before them. */
    @Test
    void binding_otherPersonOfTheSamePair_binds() {
        List<OwnerProof> proofs = List.of(paper("p1", A, 1, at(11)), paper("p2", R, 12, null));

        assertBinds("01RECORDQ", home("c1", Q, proofs, other(1, "c1", "p1", A, R, 20), same(2, "c1", "p2", R, Q, 22)));
    }

    /** Two answers about one owner: "A is not R" says nothing against "A is Q". */
    @Test
    void binding_bothAnswersAboutOneOwner_binds() {
        List<OwnerProof> ofA = List.of(paper("p1", A, 1, null));

        assertBinds("01RECORDQ", home("c1", R, ofA, other(1, "c1", "p1", A, R, 11)),
                home("c2", Q, ofA, same(2, "c2", "p1", A, Q, 12)));
    }

    /** What has been corrected leads no chain on: R is not Q after all, so nothing speaks against evidence of Q recorded since. */
    @Test
    void binding_chainOverACorrectedAnswer_binds() {
        OwnerRef third = OwnerRef.party("01RECORDS");
        List<OwnerProof> proofs = List.of(paper("p1", A, 1, at(11)), paper("p2", R, 12, at(15)), paper("p3", Q, 17, null));

        assertBinds("01RECORDS", home("c1", R, proofs, other(5, "c1", "p1", A, R, 20)),
                home("c2", Q, proofs, same(2, "c2", "p2", R, Q, 15), other(3, "c2", "p2", R, Q, 16)),
                home("c3", third, proofs, same(4, "c3", "p3", Q, third, 18)));
    }

    /** No answer binds in a pair in which "other person" counts about another owner of the intake. */
    @Test
    void binding_besideOtherPersonInItsPair_none() {
        List<OwnerProof> proofs = List.of(paper("p1", A, 1, at(12)), paper("p2", B, 12, null));

        assertBindsNothing(home("c1", R, proofs, other(1, "c1", "p1", A, R, 11), same(2, "c1", "p2", B, R, 13)));
        assertBinds("01RECORDR", home("c1", R, proofs, same(2, "c1", "p2", B, R, 13)));
    }

    /** The landlord's own home comes before any answer that leads to another record. */
    @Test
    void binding_ownHomeFirst() {
        List<OwnerProof> proofs = List.of(paper("p1", A, 1, null));
        CaseFacts away = home("c2", Q, proofs, same(1, "c2", "p1", A, Q, 11));

        assertBindsNothing(home("c1", A, proofs), away);

        List<OwnerProof> ended = List.of(paper("p1", A, 1, at(12)));
        assertBindsNothing(home("c1", A, ended), home("c2", Q, ended, same(1, "c2", "p1", A, Q, 11)));

        List<OwnerProof> earlierOther = List.of(paper("p0", B, 0, at(10)), paper("p1", A, 11, null));
        assertBinds("01RECORDQ", home("c1", A, earlierOther, other(5, "c1", "p0", B, A, 10)),
                home("c2", Q, earlierOther, same(1, "c2", "p1", A, Q, 12)));

        List<OwnerProof> ofTheTarget = List.of(paper("p1", A, 1, at(11)), paper("p2", Q, 12, null));
        assertBinds("01RECORDQ", home("c1", Q, ofTheTarget), home("c2", Q, ofTheTarget, same(1, "c2", "p1", A, Q, 11)));
    }

    @Test
    void binding_firstLeadsAway_nextBinds() {
        List<OwnerProof> proofs = List.of(paper("p1", A, 1, at(11)), paper("p2", R, 12, null));
        CaseFacts own = home("c1", R, proofs);
        CaseFacts away = home("c2", Q, proofs, same(1, "c2", "p1", A, Q, 11));
        CaseFacts back = openWinner("c3", R, true, proofs, same(2, "c3", "p1", A, R, 13));

        assertBinds("01RECORDR", own, away, back);
    }

    /** Evidence named the owners of two homes: the one recorded last says whose home is the landlord's own. */
    @Test
    void binding_latestEvidenceDecides() {
        List<OwnerProof> proofs = List.of(paper("p1", R, 1, at(5)), paper("p2", Q, 6, at(11)), paper("p3", A, 12, null));

        assertBinds("01RECORDQ", home("c1", R, proofs, same(1, "c1", "p3", A, R, 13)),
                home("c2", Q, proofs, same(2, "c2", "p3", A, Q, 14)));

        List<OwnerProof> correctedBack = List.of(paper("p1", R, 1, at(5)), paper("p2", Q, 6, at(11)), paper("p4", R, 12, at(13)),
                paper("p3", A, 14, null));
        assertBinds("01RECORDR", home("c1", R, correctedBack, same(3, "c1", "p3", A, R, 16)),
                home("c2", Q, correctedBack, same(2, "c2", "p3", A, Q, 15)));

        // The winner of the second pair is gone, so its landlord is not known; it comes back and decides again
        assertBinds("01RECORDR", home("c1", R, proofs, same(1, "c1", "p3", A, R, 13)),
                openWinner("c2", null, false, proofs, same(2, "c2", "p3", A, Q, 14)));
        assertBinds("01RECORDQ", home("c1", R, proofs, same(1, "c1", "p3", A, R, 13)),
                openWinner("c2", Q, true, proofs, same(2, "c2", "p3", A, Q, 14)));
    }

    // ==================== what ties, ends and is due ====================

    @Test
    void ties_eachPair() {
        List<OwnerProof> ofA = List.of(paper("p1", A, 1, null));
        CaseFacts bound = home("c1", R, ofA, same(1, "c1", "p1", A, R, 11));
        CaseFacts later = home("c2", Q, ofA, same(2, "c2", "p1", A, Q, 12));

        assertTrue(ties(bound, bound, later));
        assertFalse(ties(later, bound, later), "only the answer that binds ties");

        CaseFacts own = home("c3", A, ofA);
        assertTrue(ties(own, own));
        assertTrue(ties(own, own, bound));
        assertFalse(ties(bound, own, bound));
        assertFalse(ties(home("c4", R, ofA), home("c4", R, ofA)), "nobody has answered");
        assertFalse(ties(openWinner("c5", null, false, ofA), openWinner("c5", null, false, ofA)), "a winner that is gone");

        List<OwnerProof> nowEqual = List.of(paper("p1", A, 1, at(12)), paper("p2", R, 13, null));
        CaseFacts otherPerson = home("c6", R, nowEqual, other(3, "c6", "p1", A, R, 11));
        assertFalse(ties(otherPerson, otherPerson), "equal owners after an other person that counts");
    }

    // ==================== one home per decision ====================

    /** The case that stands in the way of a decision, or none. */
    private static String inTheWay(CaseFacts decided, CaseFacts... others) {
        List<CaseFacts> all = Stream.concat(Stream.of(others), Stream.of(decided)).toList();
        return CaseOwnerAnswerPolicy.tiedToAnotherHome(decided, all).map(facts -> facts.row().getId()).orElse("none");
    }

    @Test
    void anotherHome_eachPair() {
        List<OwnerProof> ofA = List.of(paper("p1", A, 1, null));
        CaseFacts bound = home("c1", R, ofA, same(1, "c1", "p1", A, R, 11));
        CaseFacts own = home("c2", A, ofA);
        CaseFacts samePerson = home("c3", Q, ofA, same(2, "c3", "p1", A, Q, 12));

        assertEquals("c1", inTheWay(samePerson, bound));
        assertEquals("c2", inTheWay(samePerson, own));
        assertEquals("c2", inTheWay(home("c4", A, ofA), own), "two homes of the landlord themselves");
        assertEquals("none", inTheWay(samePerson));
        assertEquals("none", inTheWay(samePerson, home("c5", U, ofA)), "a pair that ties nothing");
    }

    @Test
    void anotherHome_decisionThatNamesNone() {
        List<OwnerProof> ofA = List.of(paper("p1", A, 1, null));
        CaseFacts own = home("c1", A, ofA);

        assertEquals("none", inTheWay(home("c2", Q, ofA, other(1, "c2", "p1", A, Q, 11)), own), "another person");
        assertEquals("none", inTheWay(home("c3", U, ofA, same(2, "c3", "p1", A, U, 11)), own), "an account on a side");
        assertEquals("none", inTheWay(openWinner("c4", Q, true, ofA, same(3, "c4", "p1", A, Q, 11)), own), "an open winner");
        CaseFacts besideAResult = cannotBind(home("c5", Q, ofA, same(4, "c5", "p1", A, Q, 11)));
        assertEquals("none", inTheWay(besideAResult, own), "nothing binds beside a result of the lead");
        assertEquals("c1", inTheWay(cannotBind(home("c6", A, ofA)), own), "equal owners name the home all the same");
    }

    /** What ties the intake elsewhere has to be a home, and another one. */
    @Test
    void anotherHome_otherPairNamesNoneOrTheSame() {
        List<OwnerProof> ofA = List.of(paper("p1", A, 1, null));
        CaseFacts samePerson = completedWinner("c1", R, ofA, same(2, "c1", "p1", A, R, 12));

        assertEquals("none", inTheWay(samePerson, openWinner("c2", Q, true, ofA, same(1, "c2", "p1", A, Q, 11))));
        assertEquals("none", inTheWay(samePerson, completedWinner("c3", R, ofA, same(1, "c3", "p1", A, R, 11))));
    }

    @Test
    void ends_eachCondition() {
        OwnerProof inForce = paper("p1", A, 1, null);
        List<OwnerProof> ofA = List.of(inForce);
        CaseOwnerAnswer answer = same(1, "c1", "p1", A, R, 11);

        assertTrue(ends(inForce, home("c1", R, ofA, answer)));
        assertFalse(ends(inForce, cannotBind(home("c1", R, ofA, answer))),
                "a completed row, a row that is no longer the current one, another selection, or a lead with a result");
        assertFalse(ends(null, home("c1", R, ofA, answer)), "nothing is in force");
        assertFalse(ends(inForce, home("c1", R, ofA, other(1, "c1", "p1", A, R, 11))));
        assertFalse(ends(inForce, home("c1", R, ofA)));

        OwnerProof ofB = paper("p2", B, 12, null);
        List<OwnerProof> both = List.of(paper("p1", A, 1, at(11)), ofB);
        assertFalse(ends(ofB, home("c1", R, both, answer)), "nobody has said who B is");
        assertFalse(ends(inForce, home("c1", R, ofA, answer), home("c2", A, ofA)), "the landlord has a home of their own");
    }

    /** The evidence of a second landlord ends when a counting answer about them names the same record, in this pair or another. */
    @Test
    void ends_twoOwnersOfOnePair() {
        OwnerProof ofB = paper("p2", B, 12, null);
        List<OwnerProof> both = List.of(paper("p1", A, 1, at(11)), ofB);
        CaseOwnerAnswer first = same(1, "c1", "p1", A, R, 11);

        assertTrue(ends(ofB, home("c1", R, both, first, same(2, "c1", "p2", B, R, 13))));
        assertTrue(ends(ofB, home("c1", R, both, first), home("c2", R, both, same(2, "c2", "p2", B, R, 13))));
        assertFalse(ends(ofB, home("c1", R, both, first), home("c2", Q, both, same(2, "c2", "p2", B, Q, 13))),
                "another target than the record the intake is bound to");
    }

    @Test
    void due_eachOwner() {
        List<OwnerProof> both = List.of(paper("p1", A, 1, at(11)), paper("p2", B, 12, null));

        assertEquals(List.of(A, B), due(home("c1", R, both)));
        assertEquals(List.of(B), due(home("c1", R, both, other(1, "c1", "p1", A, R, 11))),
                "an other person about one owner does not hide the next");
        assertEquals(List.of(), due(home("c1", R, both, other(1, "c1", "p1", A, R, 11), other(2, "c1", "p2", B, R, 13))));
        assertEquals(List.of(), due(home("c1", R, List.of(paper("p1", A, 1, at(9))))), "over before the decision");
        assertEquals(List.of(A), due(home("c1", U, List.of(paper("p1", A, 1, null)))));
        assertEquals(List.of(U), due(home("c1", R, List.of(account("p1", U, 1, null)))));
    }

    @Test
    void due_twoAccountsOpenWinner_no() {
        assertEquals(List.of(), due(openWinner("c1", U, true, List.of(account("p1", V, 1, null)))));
    }

    @Test
    void due_sameRecordOpenWinner_no() {
        assertEquals(List.of(), due(openWinner("c1", R, true, List.of(paper("p1", R, 1, null)))));
    }

    @Test
    void due_recordsOpenWinner_yes() {
        assertEquals(List.of(A), due(openWinner("c1", R, true, List.of(paper("p1", A, 1, null)))));
    }

    @Test
    void due_unknownOther_no() {
        assertEquals(List.of(), due(home("c1", null, List.of(paper("p1", A, 1, null)))));
        assertEquals(List.of(), due(openWinner("c1", null, true, List.of(paper("p1", A, 1, null)))));
    }

    @Test
    void due_winnerGone_no() {
        assertEquals(List.of(), due(openWinner("c1", null, false, List.of(paper("p1", A, 1, null)))));
    }

    /** The answer stands, and new evidence of the old owner is accepted: the same answer would end it, so it is due again. */
    @Test
    void due_evidenceOfTheOldOwnerAgain_yes() {
        List<OwnerProof> again = List.of(paper("p1", A, 1, at(11)), paper("p2", A, 12, null));

        assertEquals(List.of(A), due(home("c1", R, again, same(1, "c1", "p1", A, R, 11))));
        assertEquals(List.of(), due(cannotBind(home("c1", R, again, same(1, "c1", "p1", A, R, 11)))));
        assertEquals(List.of(), due(home("c1", R, List.of(paper("p1", A, 1, at(11))), same(1, "c1", "p1", A, R, 11))),
                "nothing is in force");
        CaseFacts elsewhere = home("c2", R, again, same(1, "c2", "p1", A, R, 11));
        assertEquals(List.of(A), CaseOwnerAnswerPolicy.due(home("c1", R, again), List.of(home("c1", R, again), elsewhere)),
                "here the owner was never answered about");
        List<OwnerProof> ofTwo = List.of(paper("p1", A, 1, at(11)), paper("p2", B, 12, null));
        CaseFacts binds = home("c2", R, ofTwo, same(1, "c2", "p1", A, R, 11));
        CaseFacts otherTarget = home("c3", Q, ofTwo, same(5, "c3", "p2", B, Q, 14));
        assertEquals(List.of(A), CaseOwnerAnswerPolicy.due(otherTarget, List.of(binds, otherTarget)),
                "the same answer about B again would end nothing; A was never answered about here");
    }

    /** The stored answer is about somebody else; the same answer about the new evidence would not be. */
    @Test
    void due_repeatAboutNewEvidence_yes() {
        List<OwnerProof> proofs = List.of(paper("p1", B, 1, at(11)), paper("p2", A, 12, at(15)), paper("p3", A, 21, null));
        CaseFacts otherPerson = home("c1", A, proofs, other(2, "c1", "p1", B, A, 20));
        CaseFacts pair = home("c2", Q, proofs, same(1, "c2", "p2", A, Q, 13));

        assertBindsNothing(otherPerson, pair);
        assertEquals(List.of(B, A), CaseOwnerAnswerPolicy.due(pair, List.of(otherPerson, pair)),
                "B for the first time, A again");
    }

    @Test
    void due_thatEvidenceNotAccepted_no() {
        List<OwnerProof> waiting = List.of(paper("p1", A, 1, at(11)), unchecked("p2", A, 12));

        assertEquals(List.of(), due(home("c1", R, waiting, same(1, "c1", "p1", A, R, 11))));
    }

    // ==================== an answer after the decision ====================

    private static final String MANAGER = "01MANAGER";
    private static final String ANOTHER = "01ANOTHER";

    private static void assertRule(Rule expected, OwnerAnswer answer, String userId, CaseFacts facts, OwnerProof about,
                                   OwnerProof inForceOrNull) {
        assertEquals(expected, CaseOwnerAnswerPolicy.ruleFor(answer, userId, facts, List.of(facts), about, inForceOrNull));
    }

    private static void assertNoQuestion(CaseFacts facts, OwnerProof about) {
        for (OwnerAnswer answer : OwnerAnswer.values()) {
            assertRule(Rule.NO_QUESTION, answer, ANOTHER, facts, about, about.inForce() ? about : null);
        }
    }

    @Test
    void rule_noQuestion_eachState() {
        OwnerProof ofA = paper("p1", A, 1, null);
        List<OwnerProof> proofs = List.of(ofA);

        assertNoQuestion(facts(undecided("c1"), null, R, proofs, true), ofA);
        assertNoQuestion(facts(ruled("c1", CaseOutcome.DIFFERENT_ASSET), null, R, proofs, true), ofA);
        assertNoQuestion(home("c1", A, proofs), ofA);
        assertNoQuestion(home("c1", V, List.of(account("p1", U, 1, null))), account("p1", U, 1, null));
        assertNoQuestion(home("c1", null, proofs), ofA);
        assertNoQuestion(openWinner("c1", null, true, proofs), ofA);
        OwnerProof over = paper("p1", A, 1, at(9));
        assertNoQuestion(home("c1", R, List.of(over)), over);
    }

    @Test
    void rule_firstAnswer_bothOpen() {
        OwnerProof ofA = paper("p1", A, 1, null);
        for (OwnerAnswer answer : OwnerAnswer.values()) {
            assertRule(Rule.ALLOWED, answer, MANAGER, home("c1", R, List.of(ofA)), ofA, ofA);
            assertRule(Rule.ALLOWED, answer, MANAGER, home("c1", U, List.of(ofA)), ofA, ofA);
            assertRule(Rule.ALLOWED, answer, MANAGER, home("c1", Q, List.of(ofA), same(1, "c1", "p1", A, R, 11)), ofA, ofA);
        }
    }

    /** Only somebody else corrects it, and an earlier author may come back; that holds also while nobody knows the other owner. */
    @Test
    void rule_correction_notByItsAuthor() {
        OwnerProof ended = paper("p1", A, 1, at(11));
        for (CaseFacts facts : List.of(home("c1", R, List.of(ended), same(1, "c1", "p1", A, R, 11)),
                openWinner("c1", null, false, List.of(ended), same(1, "c1", "p1", A, R, 11)))) {
            assertRule(Rule.BY_ITS_AUTHOR, OwnerAnswer.OTHER_PERSON, MANAGER, facts, ended, null);
            assertRule(Rule.ALLOWED, OwnerAnswer.OTHER_PERSON, ANOTHER, facts, ended, null);
            assertRule(Rule.NO_QUESTION, OwnerAnswer.SAME_PERSON, ANOTHER, facts, ended, null);
        }
    }

    @Test
    void rule_sameAgain_onlyWhereItEndsAcceptedEvidence() {
        OwnerProof first = paper("p1", A, 1, at(11));
        OwnerProof again = paper("p2", A, 12, null);
        CaseFacts facts = home("c1", R, List.of(first, again), same(1, "c1", "p1", A, R, 11));

        assertRule(Rule.ALLOWED, OwnerAnswer.SAME_PERSON, MANAGER, facts, again, again);
        assertRule(Rule.ALLOWED, OwnerAnswer.SAME_PERSON, ANOTHER, facts, again, again);
        assertRule(Rule.NO_QUESTION, OwnerAnswer.SAME_PERSON, MANAGER, cannotBind(facts), again, again);
        assertRule(Rule.NO_QUESTION, OwnerAnswer.SAME_PERSON, MANAGER, facts, again, null);
        assertRule(Rule.NO_QUESTION, OwnerAnswer.SAME_PERSON, MANAGER, facts, first, unchecked("p2", A, 12));
        assertRule(Rule.NO_QUESTION, OwnerAnswer.OTHER_PERSON, ANOTHER,
                home("c1", R, List.of(first, again), other(1, "c1", "p1", A, R, 11)), again, again);
        OwnerProof ofR = paper("p3", R, 12, null);
        assertRule(Rule.NO_QUESTION, OwnerAnswer.SAME_PERSON, MANAGER,
                home("c1", R, List.of(first, ofR), same(1, "c1", "p1", A, R, 11)), first, ofR);
    }

    /** The other owner is the one of now, else whom the answer that stands was given about. */
    @Test
    void otherOwner_nowOrStored() {
        List<OwnerProof> ofA = List.of(paper("p1", A, 1, null));

        assertEquals(Optional.of(Q), CaseOwnerAnswerPolicy.otherOwner(home("c1", Q, ofA, same(1, "c1", "p1", A, R, 11)), A));
        assertEquals(Optional.of(R),
                CaseOwnerAnswerPolicy.otherOwner(openWinner("c1", null, false, ofA, same(1, "c1", "p1", A, R, 11)), A));
        assertEquals(Optional.empty(), CaseOwnerAnswerPolicy.otherOwner(openWinner("c1", null, false, ofA), A));
    }

    /** While nobody knows the other owner, an answer that is corrected names a record that no side names any more. */
    @Test
    void storedRecords_onlyWhileTheOtherIsUnknown() {
        List<OwnerProof> both = List.of(paper("p1", A, 1, at(11)), paper("p2", B, 12, null));
        CaseOwnerAnswer[] answers = {same(1, "c1", "p1", A, Q, 11), other(2, "c1", "p1", A, R, 12), same(3, "c1", "p2", B, U, 13)};

        assertEquals(Set.of("01RECORDR"), CaseOwnerAnswerPolicy.storedRecords(openWinner("c1", null, false, both, answers)));
        assertEquals(Set.of(), CaseOwnerAnswerPolicy.storedRecords(home("c1", Q, both, answers)));
    }

    private static boolean correctionEnds(OwnerProof inForce, CaseOwnerAnswer corrected, CaseOwnerAnswer correction, CaseFacts... pairs) {
        return CaseOwnerAnswerPolicy.correctionEnds(correction, corrected, List.of(pairs), inForce);
    }

    @Test
    void correction_endsEvidenceOfTheTarget() {
        CaseOwnerAnswer said = same(1, "c1", "p1", A, R, 11);
        CaseOwnerAnswer correction = other(2, "c1", "p1", A, R, 20);
        OwnerProof bound = paper("p2", R, 12, null);
        CaseFacts pair = home("c1", R, List.of(paper("p1", A, 1, at(11)), bound), said, correction);

        assertTrue(correctionEnds(bound, said, correction, pair));
        assertTrue(correctionEnds(unchecked("p2", R, 12), said, correction, pair), "also before anybody checked it");
        assertFalse(correctionEnds(bound, null, correction, pair), "a first answer ends nothing");
        assertFalse(correctionEnds(bound, other(1, "c1", "p1", A, R, 11), correction, pair));
        assertFalse(correctionEnds(bound, correction, same(3, "c1", "p1", A, R, 21), pair));
        assertFalse(correctionEnds(bound, said, same(3, "c1", "p1", A, R, 21), pair), "the same once more corrects nothing");
        assertFalse(correctionEnds(paper("p2", R, 21, null), said, correction, pair), "recorded after it");
        assertFalse(correctionEnds(paper("p2", B, 12, null), said, correction, pair), "it names a third landlord");
        assertFalse(correctionEnds(account("p2", U, 12, null), same(1, "c1", "p1", A, U, 11), other(2, "c1", "p1", A, U, 20), pair),
                "nothing led to an account");
    }

    /** What an answer led to from the target goes with it; what another correction had found out before does not. */
    @Test
    void correction_endsEvidenceOfTargetsBehindIt() {
        CaseOwnerAnswer said = same(1, "c1", "p1", A, R, 11);
        CaseOwnerAnswer correction = other(3, "c1", "p1", A, R, 20);
        OwnerProof led = paper("p3", Q, 16, null);
        List<OwnerProof> proofs = List.of(paper("p1", A, 1, at(11)), paper("p2", R, 12, at(15)), led);
        CaseFacts pair = openWinner("c1", null, false, proofs, said, correction);

        assertTrue(correctionEnds(led, said, correction, pair, home("c2", Q, proofs, same(2, "c2", "p2", R, Q, 15))));
        assertFalse(correctionEnds(led, said, correction, pair, home("c2", Q, proofs)));

        List<OwnerProof> others = List.of(paper("p1", A, 1, at(11)), paper("p2", B, 12, at(15)), led);
        assertFalse(correctionEnds(led, said, correction, openWinner("c1", null, false, others, said, correction),
                home("c2", Q, others, same(2, "c2", "p2", B, Q, 15)), home("c3", B, others, other(4, "c3", "p1", A, B, 14))),
                "that one was about somebody else before");
    }

    // ==================== back to the record of a result ====================

    private static boolean leads(OwnerRef from, OwnerRef to, CaseFacts... ofTheLead) {
        return CaseOwnerAnswerPolicy.leadsTo(from, to, List.of(ofTheLead));
    }

    @Test
    void leadsTo_followsSamePerson() {
        List<OwnerProof> proofs = List.of(paper("p1", A, 1, at(11)), paper("p2", R, 12, at(15)));
        CaseFacts first = home("c1", R, proofs, same(1, "c1", "p1", A, R, 11));
        CaseFacts second = home("c2", Q, proofs, same(2, "c2", "p2", R, Q, 15));

        assertTrue(leads(A, R, first));
        assertTrue(leads(A, Q, second, first), "through a further one, in any order of the cases");
        assertFalse(leads(R, A, first), "never back");
        assertFalse(leads(B, R, first));
        assertFalse(leads(A, Q, first));
        assertFalse(leads(R, R, first), "its own record needs no answer");
        assertTrue(leads(A, R, openWinner("c1", null, false, proofs, same(1, "c1", "p1", A, R, 11))),
                "whether the other owner is still known does not matter");
        assertTrue(leads(A, R, home("c1", Q, proofs, same(1, "c1", "p1", A, R, 11))));
    }

    @Test
    void leadsTo_onlyWhatStands() {
        List<OwnerProof> proofs = List.of(paper("p1", A, 1, at(11)));
        CaseOwnerAnswer same = same(1, "c1", "p1", A, R, 11);

        assertFalse(leads(A, R, home("c1", R, proofs, same, other(2, "c1", "p1", A, R, 12))));
        assertTrue(leads(A, R, home("c1", R, proofs, same, other(2, "c1", "p1", A, R, 12), same(3, "c1", "p1", A, R, 13))));
        assertFalse(leads(A, R, home("c1", R, List.of(cancelled("p1", A, 1)), same)));
        assertFalse(leads(A, U, home("c1", U, proofs, same(1, "c1", "p1", A, U, 11))), "nothing leads to an account");
    }

    @Test
    void leadsTo_circle_ends() {
        List<OwnerProof> proofs = List.of(paper("p1", A, 1, at(11)), paper("p2", B, 12, at(15)));
        CaseFacts there = home("c1", B, proofs, same(1, "c1", "p1", A, B, 11));
        CaseFacts back = home("c2", A, proofs, same(2, "c2", "p2", B, A, 15));

        assertFalse(leads(A, R, there, back));
        assertFalse(leads(A, A, there, back));
    }

    // ==================== fixture ====================

    private static boolean disputed(CaseFacts facts) {
        return CaseOwnerAnswerPolicy.homeDisputed(facts);
    }

    private static void assertBinds(String record, CaseFacts... ofTheIntake) {
        assertEquals(Optional.of(record), CaseOwnerAnswerPolicy.binding(List.of(ofTheIntake)).map(CaseOwnerAnswer::targetPartyIdOrNull));
    }

    private static void assertBindsNothing(CaseFacts... ofTheIntake) {
        assertEquals(Optional.empty(), CaseOwnerAnswerPolicy.binding(List.of(ofTheIntake)));
    }

    private static boolean ties(CaseFacts facts, CaseFacts... ofTheIntake) {
        return CaseOwnerAnswerPolicy.ties(facts, List.of(ofTheIntake));
    }

    private static boolean ends(OwnerProof inForceOrNull, CaseFacts... ofTheIntake) {
        return CaseOwnerAnswerPolicy.endsEvidence(List.of(ofTheIntake), inForceOrNull);
    }

    private static List<OwnerRef> due(CaseFacts facts) {
        return CaseOwnerAnswerPolicy.due(facts, List.of(facts));
    }

    private static Instant at(int minute) {
        return Instant.parse("2026-12-24T02:00:00Z").plusSeconds(60L * minute);
    }

    /** Accepted evidence of a record, over at the given time. */
    private static OwnerProof paper(String id, OwnerRef record, int recordedAt, Instant endedAtOrNull) {
        return paper(id, record, recordedAt, endedAtOrNull, OwnerCheckState.DONE, null);
    }

    private static OwnerProof cancelled(String id, OwnerRef record, int recordedAt) {
        return paper(id, record, recordedAt, at(12), OwnerCheckState.DONE, at(12));
    }

    private static OwnerProof unchecked(String id, OwnerRef record, int recordedAt) {
        return paper(id, record, recordedAt, null, OwnerCheckState.REQUIRED, null);
    }

    private static OwnerProof paper(String id, OwnerRef record, int recordedAt, Instant voidedAt, OwnerCheckState check,
                                    Instant cancelledAt) {
        return OwnerProof.loadPaper(id, ME, new ProofBinding("01LEAD", 1, "01CHECKLIST", "scope"), "paper-check-2026-12",
                at(recordedAt), null, voidedAt, check, "01MANAGER", "Called", at(recordedAt),
                new PaperEvidence(record.id(), 0, PaperDocumentType.TITLE_CERTIFICATE, LocalDate.of(2020, 5, 4), "HS-2026-00001",
                        null, null, "01SALE", at(recordedAt), CheckMethod.IN_PERSON, List.of(), "LANDLORD", null, null, cancelledAt,
                        cancelledAt == null ? null : "01MANAGER", cancelledAt == null ? null : "Wrong person", at(recordedAt)));
    }

    /** The checked confirmation of an account. */
    private static OwnerProof account(String id, OwnerRef user, int confirmedAt, Instant voidedAtOrNull) {
        return OwnerProof.load(id, ME, "01REQUEST", new ProofBinding("01LEAD", 1, "01CHECKLIST", "scope"), user.id(),
                "owner-link-2026-11", at(confirmedAt), null, voidedAtOrNull, OwnerCheckState.DONE, 0, null, null, 0, null, null, null);
    }

    private static CaseOwnerAnswer same(long id, String caseId, String proofId, OwnerRef waiting, OwnerRef other, int at) {
        return CaseOwnerAnswer.of(id, caseId, proofId, waiting, other, OwnerAnswer.SAME_PERSON, "Asked", "01MANAGER", at(at));
    }

    private static CaseOwnerAnswer other(long id, String caseId, String proofId, OwnerRef waiting, OwnerRef other, int at) {
        return CaseOwnerAnswer.of(id, caseId, proofId, waiting, other, OwnerAnswer.OTHER_PERSON, "Asked", "01MANAGER", at(at));
    }

    /** A decided pair of the waiting intake and a home. */
    private static CaseFacts home(String caseId, OwnerRef ownerOrNull, List<OwnerProof> proofs, CaseOwnerAnswer... answers) {
        return facts(ruled(caseId, CaseOutcome.SAME_ASSET), null, ownerOrNull, proofs, true, answers);
    }

    private static CaseFacts completedWinner(String caseId, OwnerRef ownerOrNull, List<OwnerProof> proofs,
                                             CaseOwnerAnswer... answers) {
        return facts(won(caseId), new Side(WINNER, true, true, null, "01RESULT"), ownerOrNull, proofs, true, answers);
    }

    private static CaseFacts openWinner(String caseId, OwnerRef ownerOrNull, boolean live, List<OwnerProof> proofs,
                                        CaseOwnerAnswer... answers) {
        return facts(won(caseId), new Side(WINNER, live, false, ownerOrNull, null), ownerOrNull, proofs, true, answers);
    }

    private static CaseFacts cannotBind(CaseFacts facts) {
        return new CaseFacts(facts.row(), facts.side(), facts.candidateOrNull(), facts.propertyOwnerOrNull(),
                facts.otherOwnerOrNull(), facts.waitingProofs(), facts.answers(), false);
    }

    private static CaseFacts facts(DuplicateCase row, Side winnerOrNull, OwnerRef otherOrNull, List<OwnerProof> proofs,
                                   boolean canBind, CaseOwnerAnswer... answers) {
        OwnerRef checked = proofs.stream().filter(proof -> proof.accepted() && proof.inForce()).map(OwnerProof::owner).findFirst()
                .orElse(null);
        boolean namesHome = winnerOrNull == null || winnerOrNull.completed();
        return new CaseFacts(row, new Side(ME, checked != null, false, checked, null), winnerOrNull, namesHome ? otherOrNull : null,
                otherOrNull, proofs, List.of(answers), canBind);
    }

    private static DuplicateCase undecided(String id) {
        return DuplicateCase.load(id, ME, "01PROPERTY" + id, null, "P:" + id, "scope", null, CaseSignal.ADDRESS, CaseStatus.OPEN,
                null, null, null, null, null, 0L, at(0));
    }

    private static DuplicateCase ruled(String id, CaseOutcome outcome) {
        DuplicateCase row = undecided(id);
        row.decide(outcome, null, "The basis", "01MANAGER", DECIDED);
        return row;
    }

    /** Two intakes, of which the other one proceeds. */
    private static DuplicateCase won(String id) {
        DuplicateCase row = DuplicateCase.load(id, ME, null, WINNER, "I:" + id, "scope", "other", CaseSignal.INTAKE, CaseStatus.OPEN,
                null, null, null, null, null, 0L, at(0));
        row.decide(CaseOutcome.SAME_ASSET, WINNER, "The basis", "01MANAGER", DECIDED);
        return row;
    }
}
