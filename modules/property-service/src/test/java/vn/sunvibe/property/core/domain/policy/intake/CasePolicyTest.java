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
import vn.sunvibe.property.core.domain.model.intake.ScopeHash;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.CaseFacts;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.Reading;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.Side;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** Case liveness, holds and the forced property of property-create intake spec 4.10. */
class CasePolicyTest {

    private static final Instant T0 = Instant.parse("2026-11-06T02:00:00Z");
    private static final Instant T1 = T0.plusSeconds(60);
    private static final Instant T2 = T0.plusSeconds(120);
    private static final Instant T3 = T0.plusSeconds(180);
    private static final String ME = "01INTAKEME";
    private static final String OTHER = "01INTAKEOTHER";
    private static final OwnerRef OWNER = OwnerRef.user("01OWNER");
    private static final OwnerRef STRANGER = OwnerRef.user("01STRANGER");
    private static final OwnerRef RECORD = OwnerRef.party("01RECORD");
    private static final OwnerRef HOME_RECORD = OwnerRef.party("01HOMERECORD");
    private static final OwnerRef THIRD_RECORD = OwnerRef.party("01THIRDRECORD");
    /** A record whose id is the id of the user owner: the type tells them apart. */
    private static final OwnerRef SAME_ID_RECORD = OwnerRef.party("01OWNER");

    /** A side is live while open with a live source and proof on the pair's scope. */
    @Test
    void side_liveRules() {
        assertTrue(side(ME, true, null, null).live());
        assertFalse(side(ME, false, null, null).live());
    }

    @Test
    void side_completedProceedingIntake_live() {
        DuplicateCase decided = decided(intakeCase("01C"), CaseOutcome.SAME_ASSET, OTHER, T0);
        CaseFacts facts = new CaseFacts(decided, side(ME, true, OWNER, null), completedSide(OTHER, "01RESULT"), OWNER);

        assertEquals(Reading.FORCED, CasePolicy.read(facts));
        assertEquals("01RESULT", CasePolicy.namedProperty(facts));
    }

    /** An OPEN case with a dead side reads closed everywhere. */
    @Test
    void case_openWithDeadSide_readsClosed() {
        assertEquals(Reading.CLOSED, CasePolicy.read(new CaseFacts(propertyCase("01C"), side(ME, false, null, null), null, null)));
        assertEquals(Reading.CLOSED, CasePolicy.read(new CaseFacts(intakeCase("01C"), side(ME, true, null, null),
                side(OTHER, false, null, null), null)));
        assertEquals(Reading.OPEN, CasePolicy.read(new CaseFacts(propertyCase("01C"), side(ME, true, null, null), null, null)));
        assertEquals(Reading.OPEN, CasePolicy.read(new CaseFacts(intakeCase("01C"), side(ME, true, null, null),
                side(OTHER, true, null, null), null)));
    }

    /** A DECIDED case stays DECIDED, because its ruling binds: a dead side does not close it. */
    @Test
    void case_decidedStaysDecided() {
        DuplicateCase different = decided(propertyCase("01C"), CaseOutcome.DIFFERENT_ASSET, null, T0);

        assertEquals(Reading.RELEASED, CasePolicy.read(new CaseFacts(different, side(ME, false, null, null), null, OWNER)));
    }

    @Test
    void case_storedClosed_readsClosed() {
        assertEquals(Reading.CLOSED, CasePolicy.read(new CaseFacts(closed(propertyCase("01C")), side(ME, true, null, null),
                null, OWNER)));
    }

    /** spec 4.10 row 2: SAME_ASSET on a property of the checked proof's user forces it. */
    @Test
    void forcedProperty_computedFromDecidedRows() {
        DuplicateCase same = decided(propertyCase("01C"), CaseOutcome.SAME_ASSET, null, T0);
        CaseFacts facts = new CaseFacts(same, side(ME, true, OWNER, null), null, OWNER);

        assertEquals(Reading.FORCED, CasePolicy.read(facts));
        assertEquals(Optional.of("01PROPERTY"), CasePolicy.forcedProperty(List.of(facts)));
    }

    /** SP-6: only a ruling on the home itself settles what else was asked; a pair of intakes compared two leads. */
    @Test
    void homeForcedByItsOwnRuling_pairOfIntakesDoesNotCount() {
        CaseFacts onHome = new CaseFacts(decided(propertyCase("01C"), CaseOutcome.SAME_ASSET, null, T0), side(ME, true, OWNER, null), null, OWNER);
        CaseFacts waits = new CaseFacts(decided(propertyCase("01C"), CaseOutcome.SAME_ASSET, null, T0), side(ME, true, STRANGER, null), null, OWNER);
        CaseFacts apart = new CaseFacts(decided(propertyCase("01C"), CaseOutcome.DIFFERENT_ASSET, null, T0), side(ME, true, OWNER, null), null, OWNER);
        CaseFacts onLeads = new CaseFacts(decided(intakeCase("01D"), CaseOutcome.SAME_ASSET, OTHER, T0), side(ME, true, OWNER, null),
                completedSide(OTHER, "01PROPERTY"), OWNER);

        assertTrue(CasePolicy.forcedByRulingOnHome(List.of(onLeads, onHome), "01PROPERTY"));
        assertFalse(CasePolicy.forcedByRulingOnHome(List.of(onHome), "01OTHERHOME"));
        assertFalse(CasePolicy.forcedByRulingOnHome(List.of(waits, apart), "01PROPERTY"));
        assertEquals(Optional.of("01PROPERTY"), CasePolicy.forcedProperty(List.of(onLeads)));
        assertFalse(CasePolicy.forcedByRulingOnHome(List.of(onLeads), "01PROPERTY"));
    }

    /** spec 4.10 row 3: on another user's property the intake holds. */
    @Test
    void sameAsset_otherUsersProperty_waits() {
        DuplicateCase same = decided(propertyCase("01C"), CaseOutcome.SAME_ASSET, null, T0);

        assertEquals(Reading.WAITING, CasePolicy.read(new CaseFacts(same, side(ME, true, STRANGER, null), null, OWNER)));
    }

    /** Two same-user rows bind the earliest by decided_at, then id; later rows bind nothing. */
    @Test
    void forcedProperty_earliestDecisionBinds() {
        CaseFacts late = forced("01A", "01PROPLATE", T0.plusSeconds(60));
        CaseFacts early = forced("01Z", "01PROPEARLY", T0);
        CaseFacts sameTimeLowerId = forced("01B", "01PROPLOWER", T0);

        assertEquals(Optional.of("01PROPEARLY"), CasePolicy.forcedProperty(List.of(late, early)));
        assertEquals(Optional.of("01PROPLOWER"), CasePolicy.forcedProperty(List.of(early, sameTimeLowerId, late)));
    }

    /** A DECIDED SAME_ASSET holds and forces only while its waiting intake has a checked proof. */
    @Test
    void forcedProperty_uncheckedProof_flipsNothing() {
        DuplicateCase same = decided(propertyCase("01C"), CaseOutcome.SAME_ASSET, null, T0);
        CaseFacts unchecked = new CaseFacts(same, side(ME, true, null, null), null, OWNER);

        assertEquals(Reading.RELEASED, CasePolicy.read(unchecked));
        assertEquals(Optional.empty(), CasePolicy.forcedProperty(List.of(unchecked)));
    }

    /** spec 4.10 row 4: the loser waits while its winner is live and open, checked or not. */
    @Test
    void intakeCandidate_openWinner_loserWaits() {
        DuplicateCase same = decided(intakeCase("01C"), CaseOutcome.SAME_ASSET, OTHER, T0);

        assertEquals(Reading.WAITING, CasePolicy.read(new CaseFacts(same, side(ME, true, OWNER, null),
                side(OTHER, true, null, null), null)));
    }

    @Test
    void intakeCandidate_winnerDied_loserReleased() {
        DuplicateCase same = decided(intakeCase("01C"), CaseOutcome.SAME_ASSET, OTHER, T0);

        assertEquals(Reading.RELEASED, CasePolicy.read(new CaseFacts(same, side(ME, true, OWNER, null),
                side(OTHER, false, null, null), null)));
    }

    /** The waiting intake of an I: pair is the loser, whichever side of the row it sits on. */
    @Test
    void intakeCandidate_winnerIsTheCasesIntake_otherWaits() {
        DuplicateCase same = decided(intakeCase("01C"), CaseOutcome.SAME_ASSET, ME, T0);

        assertEquals(OTHER, CasePolicy.waitingIntake(same));
    }

    /** spec 4.10 row 4: a completed winner reads as SAME_ASSET on its result, by the two rows above. */
    @Test
    void intakeCandidate_completedWinner_otherOwner_waits() {
        DuplicateCase same = decided(intakeCase("01C"), CaseOutcome.SAME_ASSET, OTHER, T0);

        assertEquals(Reading.WAITING, CasePolicy.read(new CaseFacts(same, side(ME, true, STRANGER, null),
                completedSide(OTHER, "01RESULT"), OWNER)));
    }

    @Test
    void differentAsset_released() {
        DuplicateCase different = decided(propertyCase("01C"), CaseOutcome.DIFFERENT_ASSET, null, T0);

        assertEquals(Reading.RELEASED, CasePolicy.read(new CaseFacts(different, side(ME, true, OWNER, null), null, OWNER)));
    }

    @Test
    void caseState_summary() {
        assertEquals(CaseState.NONE, CasePolicy.caseState(List.of()));
        assertEquals(CaseState.OPEN, CasePolicy.caseState(List.of(Reading.OPEN, Reading.WAITING)));
        assertEquals(CaseState.WAITING, CasePolicy.caseState(List.of(Reading.RELEASED, Reading.WAITING)));
        assertEquals(CaseState.DECIDED, CasePolicy.caseState(List.of(Reading.RELEASED, Reading.FORCED)));
        assertEquals(CaseState.NONE, CasePolicy.caseState(List.of(Reading.CLOSED)));
    }

    @Test
    void pairKey_formsOfSpec() {
        String scope = "a".repeat(64);
        String other = "b".repeat(64);

        assertEquals("P:01PROP:01INTAKE:" + "a".repeat(16), PairKey.property("01PROP", "01INTAKE", scope));
        assertEquals("L:01PROP:01INTAKE:" + "a".repeat(16), PairKey.linkPlace("01PROP", "01INTAKE", scope));
        assertEquals("I:01A:01B:" + "a".repeat(16) + ":" + "b".repeat(16), PairKey.intakes("01A", scope, "01B", other));
        assertEquals("I:01A:01B:" + "a".repeat(16) + ":" + "b".repeat(16), PairKey.intakes("01B", other, "01A", scope));
    }

    /** SP-3: the links of the home are in the key, so one more link is a new question, and without a link the key stays what it was. */
    @Test
    void pairKey_withLinks() {
        String scope = "a".repeat(64);
        String withoutLinks = PairKey.property("01PROP", "01INTAKE", scope);
        String withLinks = PairKey.property("01PROP", "01INTAKE", scope, List.of("01LINKA", "01LINKB"));

        assertEquals(withoutLinks, PairKey.property("01PROP", "01INTAKE", scope, List.of()));
        assertEquals(withoutLinks + ":" + ScopeHash.sha256("01LINKA,01LINKB").substring(0, 16), withLinks);
        assertEquals(withLinks, PairKey.property("01PROP", "01INTAKE", scope, List.of("01LINKB", "01LINKA")));
        assertNotEquals(withLinks, PairKey.property("01PROP", "01INTAKE", scope, List.of("01LINKA")));
        assertNotEquals(withLinks, PairKey.property("01PROP", "01INTAKE", scope, List.of("01LINKA", "01LINKB", "01LINKC")));
        assertTrue(PairKey.property("P".repeat(36), "I".repeat(26), scope, List.of("01LINKA")).length() <= 120);
    }

    // ==================== showsAnotherOwner: brokerage-agreement BR-3 (c), E-15 (SV-215) ====================

    @Test
    void showsAnotherOwner_proofDeadBeforeTheDecision_false() {
        DuplicateCase same = decided(propertyCase("01C"), CaseOutcome.SAME_ASSET, null, T2);

        assertFalse(CasePolicy.showsAnotherOwner(same, List.of(proof(ME, STRANGER, OwnerCheckState.DONE, T0, null, T1)), OWNER));
        assertFalse(CasePolicy.showsAnotherOwner(same, List.of(proof(ME, STRANGER, OwnerCheckState.DONE, T0, T1, null)), OWNER));
    }

    @Test
    void showsAnotherOwner_proofInForceAtTheDecision_trueAlsoAfterItDies() {
        DuplicateCase same = decided(propertyCase("01C"), CaseOutcome.SAME_ASSET, null, T2);

        assertTrue(CasePolicy.showsAnotherOwner(same, List.of(proof(ME, STRANGER, OwnerCheckState.DONE, T0, null, null)), OWNER));
        assertTrue(CasePolicy.showsAnotherOwner(same, List.of(proof(ME, STRANGER, OwnerCheckState.DONE, T0, null, T3)), OWNER));
        assertTrue(CasePolicy.showsAnotherOwner(same, List.of(proof(ME, STRANGER, OwnerCheckState.DONE, T0, T3, null)), OWNER));
        assertTrue(CasePolicy.showsAnotherOwner(same, List.of(proof(ME, STRANGER, OwnerCheckState.DONE, T0, null, T2)), OWNER));
    }

    @Test
    void showsAnotherOwner_proofCheckedAfterTheDecision_true() {
        DuplicateCase same = decided(propertyCase("01C"), CaseOutcome.SAME_ASSET, null, T2);

        assertTrue(CasePolicy.showsAnotherOwner(same, List.of(proof(ME, STRANGER, OwnerCheckState.DONE, T3, null, null)), OWNER));
    }

    @Test
    void showsAnotherOwner_ownersOrUncheckedOrOtherIntakeProof_false() {
        DuplicateCase same = decided(propertyCase("01C"), CaseOutcome.SAME_ASSET, null, T2);

        assertFalse(CasePolicy.showsAnotherOwner(same, List.of(proof(ME, OWNER, OwnerCheckState.DONE, T0, null, null)), OWNER));
        assertFalse(CasePolicy.showsAnotherOwner(same, List.of(proof(ME, STRANGER, OwnerCheckState.REQUIRED, T0, null, null)),
                OWNER));
        assertFalse(CasePolicy.showsAnotherOwner(same, List.of(proof(ME, STRANGER, OwnerCheckState.REFUSED, T0, null, null)),
                OWNER));
        assertFalse(CasePolicy.showsAnotherOwner(same, List.of(proof(OTHER, STRANGER, OwnerCheckState.DONE, T0, null, null)),
                OWNER));
    }

    @Test
    void showsAnotherOwner_notADecidedSameAsset_false() {
        List<OwnerProof> live = List.of(proof(ME, STRANGER, OwnerCheckState.DONE, T0, null, null));

        assertFalse(CasePolicy.showsAnotherOwner(propertyCase("01C"), live, OWNER));
        assertFalse(CasePolicy.showsAnotherOwner(closed(propertyCase("01C")), live, OWNER));
        assertFalse(CasePolicy.showsAnotherOwner(decided(propertyCase("01C"), CaseOutcome.DIFFERENT_ASSET, null, T2), live, OWNER));
    }

    @Test
    void showsAnotherOwner_noOwner_anyCheckedProofCounts() {
        DuplicateCase same = decided(propertyCase("01C"), CaseOutcome.SAME_ASSET, null, T2);

        assertTrue(CasePolicy.showsAnotherOwner(same, List.of(proof(ME, OWNER, OwnerCheckState.DONE, T0, null, null)), null));
    }

    @Test
    void showsAnotherOwner_intakePair_readsTheWaitingIntakeOnly() {
        DuplicateCase same = decided(intakeCase("01C"), CaseOutcome.SAME_ASSET, OTHER, T2);

        assertTrue(CasePolicy.showsAnotherOwner(same, List.of(proof(ME, STRANGER, OwnerCheckState.DONE, T0, null, null)), OWNER));
        assertFalse(CasePolicy.showsAnotherOwner(same, List.of(proof(OTHER, STRANGER, OwnerCheckState.DONE, T0, null, null)),
                OWNER));
    }

    // ==================== landlord records (property-create paper-owner spec 4.10) ====================

    @Test
    void sameAsset_sameRecord_forced() {
        DuplicateCase same = decided(propertyCase("01C"), CaseOutcome.SAME_ASSET, null, T0);
        CaseFacts facts = new CaseFacts(same, side(ME, true, RECORD, null), null, RECORD);

        assertEquals(Reading.FORCED, CasePolicy.read(facts));
        assertEquals(Optional.of("01PROPERTY"), CasePolicy.forcedProperty(List.of(facts)));
    }

    @Test
    void sameAsset_recordAgainstUserOrOtherRecord_waits() {
        DuplicateCase same = decided(propertyCase("01C"), CaseOutcome.SAME_ASSET, null, T0);

        assertEquals(Reading.WAITING, CasePolicy.read(new CaseFacts(same, side(ME, true, RECORD, null), null, OWNER)));
        assertEquals(Reading.WAITING, CasePolicy.read(new CaseFacts(same, side(ME, true, SAME_ID_RECORD, null), null, OWNER)));
        assertEquals(Reading.WAITING, CasePolicy.read(new CaseFacts(same, side(ME, true, RECORD, null), null, SAME_ID_RECORD)));
        assertEquals(Reading.WAITING, CasePolicy.read(new CaseFacts(same, side(ME, true, RECORD, null), null, null)),
                "an owner that is not known equals nobody");
        assertEquals(Reading.WAITING, CasePolicy.read(new CaseFacts(same, side(ME, true, OWNER, null), null, RECORD)));
    }

    @Test
    void sameAsset_uncheckedPaper_released() {
        DuplicateCase same = decided(propertyCase("01C"), CaseOutcome.SAME_ASSET, null, T0);

        assertEquals(Reading.RELEASED, CasePolicy.read(new CaseFacts(same, side(ME, true, null, null), null, RECORD)));
    }

    @Test
    void showsAnotherOwner_acceptedPaperOnAUsersHome_true() {
        DuplicateCase same = decided(propertyCase("01C"), CaseOutcome.SAME_ASSET, null, T2);

        assertTrue(CasePolicy.showsAnotherOwner(same, List.of(paper(RECORD, null, null)), OWNER));
        assertTrue(CasePolicy.showsAnotherOwner(same, List.of(paper(RECORD, T3, null)), OWNER), "withdrawn after the decision");
        assertTrue(CasePolicy.showsAnotherOwner(same, List.of(paper(RECORD, null, null)), SAME_ID_RECORD));
        assertFalse(CasePolicy.showsAnotherOwner(same, List.of(paper(RECORD, T1, null)), OWNER), "withdrawn before it");
    }

    @Test
    void showsAnotherOwner_cancelledPaper_false() {
        DuplicateCase same = decided(propertyCase("01C"), CaseOutcome.SAME_ASSET, null, T2);

        assertFalse(CasePolicy.showsAnotherOwner(same, List.of(paper(RECORD, null, T3)), OWNER));
    }

    @Test
    void showsAnotherOwner_sameRecord_false() {
        DuplicateCase same = decided(propertyCase("01C"), CaseOutcome.SAME_ASSET, null, T2);

        assertFalse(CasePolicy.showsAnotherOwner(same, List.of(paper(RECORD, null, null)), RECORD));
    }

    // ==================== the first table of property-create paper-owner spec 4.10: a record on a side ====================

    @Test
    void read_paper_winnerOpen_waits() {
        for (OwnerRef other : new OwnerRef[]{HOME_RECORD, RECORD, null}) {
            assertEquals(Reading.WAITING, CasePolicy.read(onPaper(sameAsset(intakeCase("01C"), OTHER), side(OTHER, true, other, null),
                    RECORD, other, samePerson("01C", RECORD, HOME_RECORD))), "line 1, whoever the other owner is");
        }
        DuplicateCase ruledLater = decided(intakeCase("01C"), CaseOutcome.SAME_ASSET, OTHER, T1);
        assertEquals(Reading.WAITING, CasePolicy.read(onPaper(ruledLater, side(OTHER, false, null, null), RECORD, null,
                samePerson("01C", RECORD, HOME_RECORD))), "the winner is gone, and the evidence is from before the ruling");
        DuplicateCase ruledBefore = decided(intakeCase("01C"), CaseOutcome.SAME_ASSET, OTHER, T0.minusSeconds(60));
        assertEquals(Reading.RELEASED, CasePolicy.read(onPaper(ruledBefore, side(OTHER, false, null, null), RECORD, null,
                samePerson("01C", RECORD, HOME_RECORD))), "accepted after the ruling");
    }

    /** property-create PL-47: only live evidence that was accepted after the ruling frees who waited, for each pair apart. */
    @Test
    void waitsForNewCheck_timeAgainstTheRuling() {
        assertEquals(Reading.WAITING, behindOneThatIsGone(T2, RECORD, acceptedAt(T1, null)), "before the ruling");
        assertEquals(Reading.WAITING, behindOneThatIsGone(T2, RECORD, acceptedAt(T2, null)), "at its very time");
        assertEquals(Reading.RELEASED, behindOneThatIsGone(T2, RECORD, acceptedAt(T3, null)), "after it, by a call from before");

        assertEquals(Reading.RELEASED, behindOneThatIsGone(T2, null, waitingForItsCheck()), "nobody accepted it");
        assertEquals(Reading.RELEASED, behindOneThatIsGone(T2, null, acceptedAt(T1, T3)), "voided");
        assertEquals(Reading.RELEASED, behindOneThatIsGone(T2, null, acceptedAt(T1, null)), "a stop of everything killed it");
        assertEquals(Reading.WAITING, behindOneThatIsGone(T2, RECORD, acceptedAt(T3, T3), acceptedAt(T1, null)),
                "what is over frees nobody");

        assertEquals(Reading.RELEASED, behindOneThatIsGone(T1, RECORD, acceptedAt(T2, null)), "the pair that was ruled first");
        assertEquals(Reading.WAITING, behindOneThatIsGone(T3, RECORD, acceptedAt(T2, null)), "the pair that was ruled later");
        assertEquals(Reading.RELEASED, behindOneThatIsGone(T2, OWNER, proofOf(OWNER)), "an account confirmed itself");
    }

    /** How the intake reads that waits behind a winner without live evidence, by a ruling of this time. */
    private static Reading behindOneThatIsGone(Instant ruledAt, OwnerRef presentOrNull, OwnerProof... proofs) {
        DuplicateCase row = decided(intakeCase("01C"), CaseOutcome.SAME_ASSET, OTHER, ruledAt);
        return CasePolicy.read(new CaseFacts(row, side(ME, presentOrNull != null, presentOrNull, null),
                side(OTHER, false, null, null), null, null, List.of(proofs), List.of(), true));
    }

    /** Evidence of the record by a call at T0. */
    private static OwnerProof acceptedAt(Instant checkedAt, Instant voidedAt) {
        return OwnerProof.loadPaper("01PROOF" + checkedAt, ME, new ProofBinding("01LEAD", 1, "01CHECKLIST", "scope"),
                "paper-check-2026-12", T0, null, voidedAt, OwnerCheckState.DONE, "01MANAGER", "Called", checkedAt,
                new PaperEvidence(RECORD.id(), 0, PaperDocumentType.TITLE_CERTIFICATE, LocalDate.of(2020, 5, 4), "HS-2026-00001",
                        null, null, "01SALE", T0, CheckMethod.IN_PERSON, List.of(), "LANDLORD", null, null, null, null, null, T0));
    }

    private static OwnerProof waitingForItsCheck() {
        return OwnerProof.recorded("01PROOF", ME, new ProofBinding("01LEAD", 1, "01CHECKLIST", "scope"),
                new PaperEvidence(RECORD.id(), 0, PaperDocumentType.TITLE_CERTIFICATE, LocalDate.of(2020, 5, 4), "HS-2026-00001",
                        "Record Holder", "+84990000000", "01SALE", T0, null, List.of(), null, null, null, null, null, null, null));
    }

    @Test
    void read_paper_noLiveProof_released() {
        CaseFacts facts = onPaper(sameAsset(propertyCase("01C"), null), null, null, HOME_RECORD,
                otherPerson("01C", RECORD, HOME_RECORD));

        assertEquals(Reading.RELEASED, CasePolicy.read(facts), "line 2 comes before line 4");
    }

    @Test
    void read_paper_otherPersonThenEqualOwners_waits() {
        CaseFacts facts = onPaper(sameAsset(propertyCase("01C"), null), null, HOME_RECORD, HOME_RECORD,
                otherPerson("01C", RECORD, HOME_RECORD));

        assertEquals(Reading.WAITING, CasePolicy.read(facts), "line 4");
        assertEquals(Optional.empty(), CasePolicy.forcedProperty(List.of(facts)));
    }

    @Test
    void read_paper_sameOwner_forced() {
        CaseFacts facts = onPaper(sameAsset(propertyCase("01C"), null), null, HOME_RECORD, HOME_RECORD,
                samePerson("01C", RECORD, HOME_RECORD));

        assertEquals(Reading.FORCED, CasePolicy.read(facts), "line 5");
        assertEquals(Reading.FORCED, CasePolicy.read(onPaper(sameAsset(intakeCase("01C"), OTHER), completedSide(OTHER, "01RESULT"),
                HOME_RECORD, HOME_RECORD)), "line 5, on the result of a completed winner");
    }

    @Test
    void read_paper_noAnswer_waits() {
        assertEquals(Reading.WAITING, CasePolicy.read(onPaper(sameAsset(propertyCase("01C"), null), null, RECORD, HOME_RECORD)));
        assertEquals(Reading.WAITING, CasePolicy.read(onPaper(sameAsset(propertyCase("01C"), null), null, RECORD, OWNER)));
        assertEquals(Reading.WAITING, CasePolicy.read(onPaper(sameAsset(propertyCase("01C"), null), null, OWNER, HOME_RECORD)));
    }

    @Test
    void read_paper_samePersonOldOwner_waits() {
        assertEquals(Reading.WAITING, CasePolicy.read(onPaper(sameAsset(propertyCase("01C"), null), null, THIRD_RECORD, HOME_RECORD,
                samePerson("01C", RECORD, HOME_RECORD))));
    }

    /** One pair alone never gets line 6: the duplicate gate of a create reads it like this. */
    @Test
    void readAmong_samePersonTiedElsewhere_released() {
        CaseFacts own = onPaper(sameAsset(propertyCase("01A", "01HOME"), null), null, RECORD, RECORD);
        CaseFacts named = onPaper(sameAsset(propertyCase("01C"), null), null, RECORD, HOME_RECORD,
                samePerson("01C", RECORD, HOME_RECORD));

        assertEquals(Reading.RELEASED, CasePolicy.readAmong(named, List.of(own, named)));
        assertEquals(Reading.FORCED, CasePolicy.readAmong(own, List.of(own, named)));
        assertEquals(Reading.WAITING, CasePolicy.read(named));
        assertEquals(Reading.WAITING, CasePolicy.readAmong(named, List.of(named)), "nothing else ties the intake");
    }

    @Test
    void readAmong_openWinnerOrOtherPersonTiedElsewhere_waits() {
        CaseFacts own = onPaper(sameAsset(propertyCase("01A", "01HOME"), null), null, RECORD, RECORD);
        CaseFacts open = onPaper(sameAsset(intakeCase("01C"), OTHER), side(OTHER, true, HOME_RECORD, null), RECORD, HOME_RECORD,
                samePerson("01C", RECORD, HOME_RECORD));
        CaseFacts otherPerson = onPaper(sameAsset(propertyCase("01D"), null), null, RECORD, HOME_RECORD,
                otherPerson("01D", RECORD, HOME_RECORD));

        assertEquals(Reading.WAITING, CasePolicy.readAmong(open, List.of(own, open)), "line 1 comes first");
        assertEquals(Reading.WAITING, CasePolicy.readAmong(otherPerson, List.of(own, otherPerson)), "line 4 comes first");
        CaseFacts formerOwner = onPaper(sameAsset(propertyCase("01E"), null), null, RECORD, HOME_RECORD,
                otherPerson("01E", THIRD_RECORD, HOME_RECORD), samePerson("01E", RECORD, HOME_RECORD));
        assertEquals(Reading.WAITING, CasePolicy.readAmong(formerOwner, List.of(own, formerOwner)),
                "line 4 speaks of every owner the intake has had");
    }

    @Test
    void readAmong_tiedElsewhereLeadWithResult_waits() {
        CaseFacts own = onPaper(sameAsset(propertyCase("01A", "01HOME"), null), null, RECORD, RECORD);
        CaseFacts named = onPaper(sameAsset(propertyCase("01C"), null), null, RECORD, HOME_RECORD,
                samePerson("01C", RECORD, HOME_RECORD));
        CaseFacts cannotBind = new CaseFacts(named.row(), named.side(), named.candidateOrNull(), named.propertyOwnerOrNull(),
                named.otherOwnerOrNull(), named.waitingProofs(), named.answers(), false);

        assertEquals(Reading.WAITING, CasePolicy.readAmong(cannotBind, List.of(own, cannotBind)));
    }

    @Test
    void readAmong_accountSideTiedElsewhere_waits() {
        CaseFacts ownOnPaper = onPaper(sameAsset(propertyCase("01A", "01HOME"), null), null, RECORD, RECORD);
        CaseFacts homeOfAnAccount = onPaper(sameAsset(propertyCase("01C"), null), null, RECORD, STRANGER,
                samePerson("01C", RECORD, STRANGER));
        assertEquals(Reading.WAITING, CasePolicy.readAmong(homeOfAnAccount, List.of(ownOnPaper, homeOfAnAccount)));

        CaseFacts ownOfAnAccount = onPaper(sameAsset(propertyCase("01A", "01HOME"), null), null, OWNER, OWNER);
        CaseFacts homeOfARecord = onPaper(sameAsset(propertyCase("01C"), null), null, OWNER, HOME_RECORD,
                samePerson("01C", OWNER, HOME_RECORD));
        assertEquals(Reading.FORCED, CasePolicy.readAmong(ownOfAnAccount, List.of(ownOfAnAccount, homeOfARecord)));
        assertEquals(Reading.WAITING, CasePolicy.readAmong(homeOfARecord, List.of(ownOfAnAccount, homeOfARecord)));
    }

    @Test
    void readAmong_noAnswerTiedElsewhere_waits() {
        CaseFacts own = onPaper(sameAsset(propertyCase("01A", "01HOME"), null), null, RECORD, RECORD);
        CaseFacts silent = onPaper(sameAsset(propertyCase("01C"), null), null, RECORD, HOME_RECORD);

        assertEquals(Reading.WAITING, CasePolicy.readAmong(silent, List.of(own, silent)));
    }

    private static DuplicateCase sameAsset(DuplicateCase row, String proceedingOrNull) {
        return decided(row, CaseOutcome.SAME_ASSET, proceedingOrNull, T0);
    }

    /** A decided case of the intake that waits, whose owner now is {@code present}, with the proofs its answers speak of. */
    private static CaseFacts onPaper(DuplicateCase row, Side winnerOrNull, OwnerRef present, OwnerRef other,
                                     CaseOwnerAnswer... answers) {
        List<OwnerProof> proofs = Stream.concat(Stream.ofNullable(present), Stream.of(answers).map(CaseOwnerAnswer::waitingOwner))
                .distinct().map(CasePolicyTest::proofOf).toList();
        boolean namesHome = winnerOrNull == null || winnerOrNull.completed();
        return new CaseFacts(row, side(ME, present != null, present, null), winnerOrNull, namesHome ? other : null, other, proofs,
                List.of(answers), true);
    }

    private static OwnerProof proofOf(OwnerRef owner) {
        ProofBinding binding = new ProofBinding("01LEAD", 1, "01CHECKLIST", "scope");
        return owner.isParty() ? OwnerProof.loadPaper(proofIdOf(owner), ME, binding, "paper-check-2026-12", T0, null, null,
                OwnerCheckState.DONE, "01MANAGER", "Called", T0, new PaperEvidence(owner.id(), 0, PaperDocumentType.TITLE_CERTIFICATE,
                        LocalDate.of(2020, 5, 4), "HS-2026-00001", null, null, "01SALE", T0, CheckMethod.IN_PERSON, List.of(),
                        "LANDLORD", null, null, null, null, null, T0))
                : OwnerProof.load(proofIdOf(owner), ME, "01REQUEST", binding, owner.id(), "owner-link-2026-11", T0, null, null,
                        OwnerCheckState.DONE, 0, null, null, 0, null, null, null);
    }

    private static String proofIdOf(OwnerRef owner) {
        return "01PROOF-" + owner.id();
    }

    private static CaseOwnerAnswer samePerson(String caseId, OwnerRef waiting, OwnerRef other) {
        return CaseOwnerAnswer.of(1L, caseId, proofIdOf(waiting), waiting, other, OwnerAnswer.SAME_PERSON, "Asked", "01MANAGER", T1);
    }

    private static CaseOwnerAnswer otherPerson(String caseId, OwnerRef waiting, OwnerRef other) {
        return CaseOwnerAnswer.of(1L, caseId, proofIdOf(waiting), waiting, other, OwnerAnswer.OTHER_PERSON, "Asked", "01MANAGER", T1);
    }

    /** Evidence of a record on this intake, accepted at T0. */
    private static OwnerProof paper(OwnerRef record, Instant withdrawnAt, Instant cancelledAt) {
        return OwnerProof.loadPaper("01PROOF", ME, new ProofBinding("01LEAD", 1, "01CHECKLIST", "scope"),
                "paper-check-2026-12", T0, withdrawnAt, cancelledAt, OwnerCheckState.DONE, "01MANAGER", "Called", T0,
                new PaperEvidence(record.id(), 0, PaperDocumentType.TITLE_CERTIFICATE, LocalDate.of(2020, 5, 4),
                        "HS-2026-00001", null, null, "01SALE", T0, CheckMethod.IN_PERSON, List.of(), "LANDLORD", null, null,
                        cancelledAt, cancelledAt == null ? null : "01MANAGER", cancelledAt == null ? null : "Wrong person",
                        T0));
    }

    private static OwnerProof proof(String intakeId, OwnerRef user, OwnerCheckState check, Instant confirmedAt,
                                    Instant withdrawnAt, Instant voidedAt) {
        return OwnerProof.load("01PROOF", intakeId, "01REQUEST", new ProofBinding("01LEAD", 1, "01CHECKLIST", "scope"), user.id(),
                "owner-link-2026-11", confirmedAt, withdrawnAt, voidedAt, check, 0, null, null, 0, null, null, null);
    }

    private static DuplicateCase decided(DuplicateCase row, CaseOutcome outcome, String proceeding, Instant at) {
        row.decide(outcome, proceeding, "The basis", "01MANAGER", at);
        return row;
    }

    private static DuplicateCase closed(DuplicateCase row) {
        row.close();
        return row;
    }

    private static CaseFacts forced(String id, String property, Instant decidedAt) {
        DuplicateCase same = decided(propertyCase(id, property), CaseOutcome.SAME_ASSET, null, decidedAt);
        return new CaseFacts(same, side(ME, true, OWNER, null), null, OWNER);
    }

    private static Side side(String intakeId, boolean live, OwnerRef checkedOwner, String resultProperty) {
        return new Side(intakeId, live, false, checkedOwner, resultProperty);
    }

    private static Side completedSide(String intakeId, String resultProperty) {
        return new Side(intakeId, true, true, null, resultProperty);
    }

    @Test
    void waitingScope_eachSide() {
        DuplicateCase pair = intakeCase("01C");
        pair.decide(CaseOutcome.SAME_ASSET, OTHER, "basis", "01MANAGER", T0);
        assertEquals("scope", CasePolicy.waitingScope(pair));
        pair.decide(CaseOutcome.SAME_ASSET, ME, "basis", "01MANAGER", T0);
        assertEquals("other", CasePolicy.waitingScope(pair));
        assertEquals("scope", CasePolicy.waitingScope(propertyCase("01D")));
    }

    private static DuplicateCase propertyCase(String id) {
        return propertyCase(id, "01PROPERTY");
    }

    private static DuplicateCase propertyCase(String id, String property) {
        return DuplicateCase.load(id, ME, property, null, "P:" + id, "scope", null, CaseSignal.ADDRESS, CaseStatus.OPEN, null,
                null, null, null, null, 0L, T0);
    }

    private static DuplicateCase intakeCase(String id) {
        return DuplicateCase.load(id, ME, null, OTHER, "I:" + id, "scope", "other", CaseSignal.INTAKE, CaseStatus.OPEN, null,
                null, null, null, null, 0L, T0);
    }
}
