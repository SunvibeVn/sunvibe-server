package vn.sunvibe.property.core.domain.model.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.ContactCheck;
import vn.sunvibe.property.core.domain.model.party.LeadSender;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The proof of property-create intake I-3, D5-7, D5-10 and the request of 4.6. */
class OwnerProofTest {

    private static final Instant NOW = Instant.parse("2026-11-06T02:00:00Z");
    private static final ProofBinding BINDING = new ProofBinding("01LEAD", 1, "01CHECKLIST", "scope");

    @Test
    void proof_liveWhileEverythingMatches() {
        assertTrue(proof().isLive(BINDING, 2));
    }

    // ==================== evidence as staff record it (property-create paper-owner spec 4.4) ====================

    @Test
    void recorded_isRequiredAndLive() {
        PaperEvidence evidence = recorded("Landlord One", "+84900000001", null, List.of(), null, null, null, null, null);

        OwnerProof proof = OwnerProof.recorded("01PROOF", "01INTAKE", BINDING, evidence);

        assertEquals("01PROOF", proof.getId());
        assertEquals("01INTAKE", proof.getIntakeId());
        assertSame(evidence, proof.evidenceOrNull());
        assertEquals(OwnerRef.party("01PARTY"), proof.owner());
        assertEquals(OwnerCheckState.REQUIRED, proof.getOwnerCheck());
        assertTrue(proof.isLive(BINDING, 3));
        assertFalse(proof.isLive(BINDING, 4), "the landlord stopped everything since");
        assertFalse(proof.accepted());
        assertNull(proof.getConfirmedAt());
        assertNull(proof.getStatementVersion());
        assertNull(proof.getOwnerCheckByUserId());
        assertNull(proof.getOwnerCheckAt());
        assertNull(proof.getOwnerCheckBasis());
    }

    @Test
    void recorded_withCheckFacts_throws() {
        String name = "Landlord One";
        String phone = "+84900000001";
        for (PaperEvidence evidence : List.of(
                recorded(null, phone, null, List.of(), null, null, null, null, null),
                recorded(name, null, null, List.of(), null, null, null, null, null),
                recorded(name, phone, CheckMethod.CALL, List.of(), null, null, null, null, null),
                recorded(name, phone, null, List.of(CheckNumber.LEAD_PHONE), null, null, null, null, null),
                recorded(name, phone, null, List.of(), "LANDLORD", null, null, null, null),
                recorded(name, phone, null, List.of(), null, PaperRefusalReason.OTHER, null, null, null),
                recorded(name, phone, null, List.of(), null, null, NOW, null, null),
                recorded(name, phone, null, List.of(), null, null, null, NOW, null),
                recorded(name, phone, null, List.of(), null, null, null, null, NOW))) {
            assertThrows(IllegalArgumentException.class, () -> OwnerProof.recorded("01PROOF", "01INTAKE", BINDING, evidence));
        }
        assertThrows(IllegalArgumentException.class, () -> OwnerProof.recorded("01PROOF", "01INTAKE", BINDING, null));
    }

    private static PaperEvidence recorded(String name, String phone, CheckMethod method, List<CheckNumber> numbers, String sender,
                                          PaperRefusalReason reason, Instant correctedAt, Instant cancelledAt,
                                          Instant clearedAt) {
        return new PaperEvidence("01PARTY", 3, PaperDocumentType.SALE_CONTRACT, LocalDate.of(2020, 5, 4), "HS-2026-00012", name,
                phone, "01SALE", NOW, method, numbers, sender, reason, correctedAt, cancelledAt,
                cancelledAt == null ? null : "01MANAGER", cancelledAt == null ? null : "Wrong person", clearedAt);
    }

    // ==================== the check of evidence (property-create paper-owner spec 4.4) ====================

    private static final Instant CHECKED = NOW.plusSeconds(60);
    /** The landlord was called before the paper was recorded. */
    private static final ContactCheck CALLED = new ContactCheck(NOW.minusSeconds(120), CheckMethod.CALL,
            Set.of(CheckNumber.LANDLORD_PHONE, CheckNumber.LEAD_PHONE), LeadSender.LANDLORD, "questions-2");

    private static OwnerProof waiting(PaperDocumentType type) {
        return OwnerProof.recorded("01PROOF", "01INTAKE", BINDING, new PaperEvidence("01PARTY", 3, type, LocalDate.of(2020, 5, 4),
                "HS-2026-00012", "Landlord One", "+84900000001", "01SALE", NOW, null, List.of(), null, null, null, null, null, null,
                null));
    }

    private static OwnerProof acceptedByCall() {
        OwnerProof proof = waiting(PaperDocumentType.SALE_CONTRACT);
        proof.acceptEvidence(CALLED, "01MANAGER", "Called both numbers", CHECKED);
        return proof;
    }

    /** The record holds the contact from then on, so the evidence keeps no second copy; the mark of the daily job stays empty. */
    @Test
    void accept_clearsTypedValues() {
        OwnerProof proof = acceptedByCall();

        assertEquals(OwnerCheckState.DONE, proof.getOwnerCheck());
        assertTrue(proof.accepted());
        assertTrue(proof.isLive(BINDING, 3));
        assertEquals(CALLED.contactedAt(), proof.getConfirmedAt());
        assertEquals("questions-2", proof.getStatementVersion());
        assertEquals("01MANAGER", proof.getOwnerCheckByUserId());
        assertEquals("Called both numbers", proof.getOwnerCheckBasis());
        assertEquals(CHECKED, proof.getOwnerCheckAt());
        assertEquals(new PaperEvidence("01PARTY", 3, PaperDocumentType.SALE_CONTRACT, LocalDate.of(2020, 5, 4), "HS-2026-00012",
                null, null, "01SALE", NOW, CheckMethod.CALL, List.of(CheckNumber.LEAD_PHONE, CheckNumber.LANDLORD_PHONE), "LANDLORD",
                null, null, null, null, null, null), proof.evidenceOrNull());
    }

    @Test
    void accept_byItsRecorder_throws() {
        OwnerProof proof = waiting(PaperDocumentType.TITLE_CERTIFICATE);

        assertThrows(IllegalStateException.class, () -> proof.acceptEvidence(CALLED, "01SALE", "Called", CHECKED));
        assertEquals(OwnerCheckState.REQUIRED, proof.getOwnerCheck());
        assertEquals("Landlord One", proof.evidenceOrNull().nameOnDocumentOrNull());
    }

    /** Whoever signs for the owner is not the owner (E-12). */
    @Test
    void accept_letterOfAuthority_throws() {
        OwnerProof proof = waiting(PaperDocumentType.AUTHORIZATION);

        assertThrows(IllegalStateException.class, () -> proof.acceptEvidence(CALLED, "01MANAGER", "Called", CHECKED));
        assertEquals(OwnerCheckState.REQUIRED, proof.getOwnerCheck());
    }

    /** A refusal says why and who sent the lead; what a call would leave is not kept. */
    @Test
    void refuse_storesNoCallFacts() {
        OwnerProof proof = waiting(PaperDocumentType.AUTHORIZATION);

        proof.refuseEvidence(PaperRefusalReason.DOCUMENT_MISMATCH, "NOT_ASKED", "01MANAGER", "Another home", CHECKED);

        assertEquals(OwnerCheckState.REFUSED, proof.getOwnerCheck());
        assertEquals(CHECKED, proof.getVoidedAt());
        assertFalse(proof.accepted());
        assertEquals("01MANAGER", proof.getOwnerCheckByUserId());
        assertEquals("Another home", proof.getOwnerCheckBasis());
        assertEquals(CHECKED, proof.getOwnerCheckAt());
        assertNull(proof.getConfirmedAt());
        assertNull(proof.getStatementVersion());
        assertNull(proof.evidenceOrNull().checkMethodOrNull());
        assertEquals(List.of(), proof.evidenceOrNull().numbersUsed());
        assertEquals("NOT_ASKED", proof.evidenceOrNull().leadSentByOrNull());
        assertEquals(PaperRefusalReason.DOCUMENT_MISMATCH, proof.evidenceOrNull().refusalReasonOrNull());
    }

    /** The Sale sees what they typed until the daily job clears it. */
    @Test
    void refuse_keepsTypedValues() {
        OwnerProof proof = waiting(PaperDocumentType.SALE_CONTRACT);

        proof.refuseEvidence(PaperRefusalReason.OTHER_PERSON, "STAFF", "01MANAGER", "A stranger answered", CHECKED);

        assertEquals(PaperRefusalReason.OTHER_PERSON, proof.evidenceOrNull().refusalReasonOrNull());
        assertEquals("Landlord One", proof.evidenceOrNull().nameOnDocumentOrNull());
        assertEquals("+84900000001", proof.evidenceOrNull().typedPhoneOrNull());
        assertNull(proof.evidenceOrNull().typedClearedAtOrNull());
    }

    /** Evidence is checked once, and only while it is in force. */
    @Test
    void acceptOrRefuse_notWaiting_throws() {
        OwnerProof refused = waiting(PaperDocumentType.SALE_CONTRACT);
        refused.refuseEvidence(PaperRefusalReason.OTHER, "NOT_ASKED", "01MANAGER", "Unclear", CHECKED);
        OwnerProof voided = waiting(PaperDocumentType.SALE_CONTRACT);
        voided.voidNow(NOW);
        OwnerProof withdrawn = waiting(PaperDocumentType.SALE_CONTRACT);
        withdrawn.withdraw(NOW);

        for (OwnerProof proof : List.of(acceptedByCall(), refused, voided, withdrawn)) {
            assertThrows(IllegalStateException.class, () -> proof.acceptEvidence(CALLED, "01OTHER", "Called", CHECKED));
            assertThrows(IllegalStateException.class,
                    () -> proof.refuseEvidence(PaperRefusalReason.OTHER, "NOT_ASKED", "01OTHER", "Unclear", CHECKED));
        }
    }

    @Test
    void cancel_acceptedEvidence_isVoidAndKeepsItsCheck() {
        OwnerProof proof = acceptedByCall();

        proof.cancelAcceptance("01OTHER", "Another person", CHECKED.plusSeconds(60));

        assertEquals(OwnerCheckState.DONE, proof.getOwnerCheck());
        assertFalse(proof.accepted());
        assertFalse(proof.inForce());
        assertEquals(CHECKED.plusSeconds(60), proof.getVoidedAt());
        assertEquals("01MANAGER", proof.getOwnerCheckByUserId());
        assertEquals("LANDLORD", proof.evidenceOrNull().leadSentByOrNull());
        assertEquals(CHECKED.plusSeconds(60), proof.evidenceOrNull().cancelledAtOrNull());
        assertEquals("01OTHER", proof.evidenceOrNull().cancelledByUserIdOrNull());
        assertEquals("Another person", proof.evidenceOrNull().cancelBasisOrNull());
    }

    @Test
    void cancel_deadProof_keepsItsVoidTime() {
        OwnerProof proof = acceptedByCall();
        proof.voidNow(CHECKED.plusSeconds(5));

        proof.cancelAcceptance("01OTHER", "Another person", CHECKED.plusSeconds(60));

        assertEquals(CHECKED.plusSeconds(5), proof.getVoidedAt());
        assertEquals(CHECKED.plusSeconds(60), proof.evidenceOrNull().cancelledAtOrNull());
    }

    @Test
    void cancel_notAccepted_throws() {
        OwnerProof cancelled = acceptedByCall();
        cancelled.cancelAcceptance("01OTHER", "Another person", CHECKED);
        OwnerProof refused = waiting(PaperDocumentType.SALE_CONTRACT);
        refused.refuseEvidence(PaperRefusalReason.OTHER, "NOT_ASKED", "01MANAGER", "Unclear", CHECKED);

        for (OwnerProof proof : List.of(waiting(PaperDocumentType.SALE_CONTRACT), refused, cancelled)) {
            assertThrows(IllegalStateException.class, () -> proof.cancelAcceptance("01OTHER", "Again", CHECKED.plusSeconds(9)));
        }
    }

    /** Thirty days after its end: what is left says that somebody recorded a paper, and nobody's name or phone. */
    @Test
    void typedCleared_erasesBothValuesOnce() {
        OwnerProof refused = waiting(PaperDocumentType.SALE_CONTRACT);
        refused.refuseEvidence(PaperRefusalReason.OTHER, "NOT_ASKED", "01MANAGER", "Unclear", CHECKED);

        refused.typedCleared(CHECKED.plusSeconds(9));

        assertEquals(new PaperEvidence("01PARTY", 3, PaperDocumentType.SALE_CONTRACT, LocalDate.of(2020, 5, 4), "HS-2026-00012",
                null, null, "01SALE", NOW, null, List.of(), "NOT_ASKED", PaperRefusalReason.OTHER, null, null, null, null,
                CHECKED.plusSeconds(9)), refused.evidenceOrNull());
        assertEquals(CHECKED, refused.getVoidedAt());
        assertThrows(IllegalStateException.class, () -> refused.typedCleared(CHECKED.plusSeconds(99)));
        assertThrows(IllegalStateException.class, () -> acceptedByCall().typedCleared(CHECKED));
        assertThrows(IllegalStateException.class, () -> proof().typedCleared(CHECKED));
    }

    @Test
    void accountProof_paperCommands_throw() {
        OwnerProof waiting = proof();
        OwnerProof done = proof();
        done.checkDone(NOW);

        assertThrows(IllegalStateException.class, () -> waiting.acceptEvidence(CALLED, "01MANAGER", "Called", CHECKED));
        assertThrows(IllegalStateException.class,
                () -> waiting.refuseEvidence(PaperRefusalReason.OTHER, "NOT_ASKED", "01MANAGER", "Unclear", CHECKED));
        assertThrows(IllegalStateException.class, () -> done.cancelAcceptance("01MANAGER", "Another person", CHECKED));
        assertEquals(NOW, waiting.getConfirmedAt());
        assertTrue(waiting.inForce());
        assertTrue(done.accepted());
    }

    /** D5-10: losing sign-in kills every proof made before it, even if the account is back. */
    @Test
    void proof_lossCountChanged_notLive() {
        assertFalse(proof().isLive(BINDING, 3));
    }

    @Test
    void proof_otherBinding_notLive() {
        OwnerProof proof = proof();

        assertFalse(proof.isLive(new ProofBinding("01OTHER", 1, "01CHECKLIST", "scope"), 2));
        assertFalse(proof.isLive(new ProofBinding("01LEAD", 2, "01CHECKLIST", "scope"), 2));
        assertFalse(proof.isLive(new ProofBinding("01LEAD", 1, "01OTHER", "scope"), 2));
        assertFalse(proof.isLive(new ProofBinding("01LEAD", 1, "01CHECKLIST", "other"), 2));
    }

    @Test
    void proof_withdrawnOrVoided_notLive() {
        OwnerProof withdrawn = proof();
        withdrawn.withdraw(NOW);
        OwnerProof voided = proof();
        voided.voidNow(NOW);

        assertFalse(withdrawn.isLive(BINDING, 2));
        assertFalse(voided.isLive(BINDING, 2));
        assertFalse(withdrawn.inForce());
    }

    @Test
    void check_startThenEntry_done_startingManagerKept_hashCleared_expiryKept() {
        OwnerProof proof = proof();
        Instant expires = NOW.plusSeconds(600);
        proof.startCheck("hash", expires, "01MANAGER", "Called first", NOW);

        assertTrue(proof.phraseOpen(NOW));
        proof.checkDone(NOW);

        assertEquals(OwnerCheckState.DONE, proof.getOwnerCheck());
        assertEquals("01MANAGER", proof.getOwnerCheckByUserId());
        assertNull(proof.getPhraseHash());
        assertEquals(expires, proof.getPhraseExpiresAt());
        assertFalse(proof.phraseOpen(NOW));
    }

    @Test
    void check_startAgain_replacesPhraseAndZeroesCounter() {
        OwnerProof proof = proof();
        proof.startCheck("first", NOW.plusSeconds(600), "01MANAGER", "Called first", NOW);
        proof.countWrongPhrase();

        proof.startCheck("second", NOW.plusSeconds(900), "01OTHER", "Called again", NOW);

        assertEquals("second", proof.getPhraseHash());
        assertEquals(0, proof.getPhraseFailedAttempts());
        assertEquals("01OTHER", proof.getOwnerCheckByUserId());
    }

    @Test
    void check_phraseExpired_notOpen() {
        OwnerProof proof = proof();
        proof.startCheck("hash", NOW.plusSeconds(600), "01MANAGER", "Called", NOW);

        assertFalse(proof.phraseOpen(NOW.plusSeconds(600)));
        assertTrue(proof.phraseOpen(NOW.plusSeconds(599)));
    }

    /** spec 4.6 step 6: the fifth wrong entry ends the phrase; the proof stays. */
    @Test
    void check_fifthWrong_endsPhrase_proofStays() {
        OwnerProof proof = proof();
        proof.startCheck("hash", NOW.plusSeconds(600), "01MANAGER", "Called", NOW);

        for (int i = 0; i < 4; i++) {
            proof.countWrongPhrase();
            assertTrue(proof.phraseOpen(NOW));
        }
        proof.countWrongPhrase();

        assertFalse(proof.phraseOpen(NOW));
        assertTrue(proof.inForce());
        assertEquals(OwnerCheckState.REQUIRED, proof.getOwnerCheck());
    }

    @Test
    void refusal_voidsAndOverwrites() {
        OwnerProof proof = proof();
        proof.startCheck("hash", NOW.plusSeconds(600), "01MANAGER", "Before the call", NOW);

        proof.refuse("01OTHER", "A stranger answered", NOW.plusSeconds(60));

        assertEquals(OwnerCheckState.REFUSED, proof.getOwnerCheck());
        assertFalse(proof.inForce());
        assertNull(proof.getPhraseHash());
        assertEquals("01OTHER", proof.getOwnerCheckByUserId());
        assertEquals("A stranger answered", proof.getOwnerCheckBasis());
        assertEquals(NOW.plusSeconds(60), proof.getOwnerCheckAt());
    }

    /** A withdrawal is stored on evidence that had ended already, and a later one moves its time (property-create paper-owner spec 4.7). */
    @Test
    void withdraw_voidedProof_keepsBothTimes() {
        OwnerProof proof = proof();
        proof.voidNow(NOW);

        proof.withdraw(NOW.plusSeconds(60));
        proof.withdraw(NOW.plusSeconds(120));

        assertEquals(NOW, proof.getVoidedAt());
        assertEquals(NOW.plusSeconds(120), proof.getWithdrawnAt());
        assertFalse(proof.inForce());
    }

    /** The later word moves the withdrawal; since when the proof is over does not move, whichever way it ended. */
    @Test
    void withdrawAgain_staysOverSinceItsFirstEnd() {
        OwnerProof withdrawn = proof();
        withdrawn.withdraw(NOW);
        for (int again = 1; again < 3; again++) {
            withdrawn.withdrawAgain(NOW.plusSeconds(again));
            assertEquals(NOW.plusSeconds(again), withdrawn.getWithdrawnAt());
            assertEquals(NOW, withdrawn.getVoidedAt());
        }

        OwnerProof voided = proof();
        voided.voidNow(NOW);
        for (int again = 1; again < 3; again++) {
            voided.withdrawAgain(NOW.plusSeconds(again));
            assertEquals(NOW.plusSeconds(again), voided.getWithdrawnAt());
            assertEquals(NOW, voided.getVoidedAt());
        }
    }

    /** spec 4.6 step 6: REFUSED, or no longer live after a start without DONE, counts as refused in the signals. */
    @Test
    void countsAsRefused_rules() {
        OwnerProof refused = proof();
        refused.refuse("01MANAGER", "Stranger", NOW);
        OwnerProof startedThenWithdrawn = proof();
        startedThenWithdrawn.startCheck("hash", NOW.plusSeconds(600), "01MANAGER", "Called", NOW);
        startedThenWithdrawn.withdraw(NOW);
        OwnerProof startedThenDone = proof();
        startedThenDone.startCheck("hash", NOW.plusSeconds(600), "01MANAGER", "Called", NOW);
        startedThenDone.checkDone(NOW);
        startedThenDone.withdraw(NOW);
        OwnerProof neverStarted = proof();
        neverStarted.withdraw(NOW);

        assertTrue(refused.countsAsRefused(false));
        assertTrue(startedThenWithdrawn.countsAsRefused(false));
        assertFalse(startedThenDone.countsAsRefused(false));
        assertFalse(neverStarted.countsAsRefused(false));
        assertFalse(proof().countsAsRefused(true));
    }

    @Test
    void request_openUntilItEnds() {
        assertTrue(request().isOpen(NOW));
        assertFalse(request().isOpen(NOW.plusSeconds(3600)));
    }

    @Test
    void request_voidDeclineAndConsume_notOpen() {
        OwnerRequest voided = request();
        voided.voidNow(NOW);
        OwnerRequest declined = request();
        declined.decline(NOW);
        OwnerRequest consumed = request();
        consumed.consume(NOW);

        assertFalse(voided.isOpen(NOW));
        assertFalse(declined.isOpen(NOW));
        assertFalse(consumed.isOpen(NOW));
        assertNull(voided.getDisplaySnapshot(), "a dead request keeps no address");
        assertNull(declined.getDisplaySnapshot());
        assertEquals("{}", consumed.getDisplaySnapshot(), "a confirmed item still shows its snapshot");
    }

    @Test
    void toString_holdsNoHashOrSnapshot() {
        assertFalse(request().toString().contains("{}"));
        assertFalse(request().toString().contains("codehash"));
        assertFalse(proof().toString().contains("scope"));
    }

    // ==================== evidence on paper (property-create paper-owner spec 4.1, 4.3, 4.4) ====================

    @Test
    void paper_liveWhileBindingAndStopsMatch() {
        OwnerProof proof = paper(OwnerCheckState.DONE, evidence(3, null, null));

        assertTrue(proof.isPaper());
        assertEquals(OwnerRef.party("01PARTY"), proof.owner());
        assertEquals(3, proof.counter());
        assertTrue(proof.isLive(BINDING, 3));
        assertFalse(proof.isLive(BINDING, 4), "the landlord stopped everything since");
        assertFalse(proof.isLive(new ProofBinding("01LEAD", 1, "01CHECKLIST", "other"), 3));
        assertNull(proof.getUserId());
        assertNull(proof.getRequestId());
        assertThrows(IllegalStateException.class, proof::getSignInLosses);
        assertFalse(proof().isPaper());
        assertEquals(OwnerRef.user("01OWNER"), proof().owner());
        assertEquals(2, proof().counter());
        assertNull(proof().evidenceOrNull());
    }

    /** The check happened: a later withdrawal or a new selection does not undo it. */
    @Test
    void paper_acceptedStaysAfterWithdrawalAndVoid() {
        OwnerProof withdrawn = paper(OwnerCheckState.DONE, evidence(0, null, null));
        withdrawn.withdraw(NOW);
        OwnerProof voided = paper(OwnerCheckState.DONE, evidence(0, null, null));
        voided.voidNow(NOW);

        assertTrue(withdrawn.accepted());
        assertTrue(voided.accepted());
        assertFalse(withdrawn.inForce());
        assertFalse(voided.inForce());
        OwnerProof account = proof();
        assertFalse(account.accepted());
        account.checkDone(NOW);
        account.withdraw(NOW);
        assertTrue(account.accepted());
    }

    @Test
    void paper_cancelled_notAccepted() {
        OwnerProof cancelled = paper(OwnerCheckState.DONE, evidence(0, null, NOW));
        cancelled.voidNow(NOW);

        assertTrue(paper(OwnerCheckState.DONE, evidence(0, null, null)).accepted());
        assertFalse(cancelled.accepted());
    }

    @Test
    void paper_waiting_notAccepted() {
        assertTrue(paper(OwnerCheckState.DONE, evidence(0, null, null)).accepted());
        assertFalse(paper(OwnerCheckState.REQUIRED, evidence(0, null, null)).accepted());
        assertFalse(paper(OwnerCheckState.REFUSED, evidence(0, null, null)).accepted());
    }

    /** A counter that is not known equals nothing, on neither side. */
    @Test
    void live_negativeCounter_false() {
        OwnerProof account = OwnerProof.create("01PROOF", "01INTAKE", "01REQUEST", BINDING, "01OWNER", "owner-link-2026-11", -1,
                NOW);

        assertFalse(account.isLive(BINDING, -1));
        assertFalse(paper(OwnerCheckState.DONE, evidence(-1, null, null)).isLive(BINDING, -1));
        assertFalse(paper(OwnerCheckState.DONE, evidence(0, null, null)).isLive(BINDING, -1));
    }

    @Test
    void stoppedAt_laterOfWithdrawalAndCorrection() {
        OwnerProof withdrawn = paper(OwnerCheckState.DONE, evidence(0, null, null));
        withdrawn.withdraw(NOW);
        OwnerProof corrected = paper(OwnerCheckState.DONE, evidence(0, NOW.plusSeconds(5), null));
        OwnerProof withdrawnFirst = paper(OwnerCheckState.DONE, evidence(0, NOW.plusSeconds(5), null));
        withdrawnFirst.withdraw(NOW);
        OwnerProof withdrawnLast = paper(OwnerCheckState.DONE, evidence(0, NOW.plusSeconds(5), null));
        withdrawnLast.withdraw(NOW.plusSeconds(9));
        OwnerProof account = proof();

        assertNull(paper(OwnerCheckState.DONE, evidence(0, null, null)).stoppedAtOrNull());
        assertEquals(NOW, withdrawn.stoppedAtOrNull());
        assertEquals(NOW.plusSeconds(5), corrected.stoppedAtOrNull());
        assertEquals(NOW.plusSeconds(5), withdrawnFirst.stoppedAtOrNull());
        assertEquals(NOW.plusSeconds(9), withdrawnLast.stoppedAtOrNull());
        assertNull(account.stoppedAtOrNull());
        account.withdraw(NOW);
        assertEquals(NOW, account.stoppedAtOrNull());
    }

    /** A corrected copy takes the place of accepted evidence: the evidence is over, and how it was checked stays a fact. */
    @Test
    void corrected_eachState() {
        Instant later = NOW.plusSeconds(60);
        OwnerProof inForce = paper(OwnerCheckState.DONE, evidence(0, null, null));
        inForce.corrected(later);
        assertEquals(later, inForce.evidenceOrNull().correctedAtOrNull());
        assertEquals(later, inForce.getVoidedAt());
        assertNull(inForce.getWithdrawnAt());
        assertTrue(inForce.accepted());
        assertFalse(inForce.inForce());
        assertEquals(CheckMethod.CALL, inForce.evidenceOrNull().checkMethodOrNull());

        OwnerProof withdrawn = paper(OwnerCheckState.DONE, evidence(0, null, null));
        withdrawn.withdraw(NOW);
        withdrawn.corrected(later);
        assertEquals(NOW, withdrawn.getWithdrawnAt());
        assertEquals(later, withdrawn.getVoidedAt());
        assertEquals(later, withdrawn.stoppedAtOrNull());

        OwnerProof correctedBefore = paper(OwnerCheckState.DONE, evidence(0, null, null));
        correctedBefore.corrected(NOW);
        correctedBefore.corrected(later);
        assertEquals(later, correctedBefore.evidenceOrNull().correctedAtOrNull(), "the last correction ends what came since");
        assertEquals(NOW, correctedBefore.getVoidedAt());

        OwnerProof account = proof();
        account.checkDone(NOW);
        for (OwnerProof other : List.of(account, paper(OwnerCheckState.REQUIRED, evidence(0, null, null)),
                paper(OwnerCheckState.REFUSED, evidence(0, null, null)), paper(OwnerCheckState.DONE, evidence(0, null, NOW)))) {
            assertThrows(IllegalStateException.class, () -> other.corrected(later));
        }
    }

    /** The check phrase belongs to accounts: evidence on paper is checked by a call or a meeting. */
    @Test
    void paper_phraseMethods_refused() {
        OwnerProof proof = paper(OwnerCheckState.REQUIRED, evidence(0, null, null));

        assertThrows(IllegalStateException.class,
                () -> proof.startCheck("hash", NOW.plusSeconds(600), "01MANAGER", "Called", NOW));
        assertThrows(IllegalStateException.class, proof::countWrongPhrase);
        assertThrows(IllegalStateException.class, () -> proof.checkDone(NOW));
        assertThrows(IllegalStateException.class, () -> proof.refuse("01MANAGER", "Stranger", NOW));
        assertEquals(OwnerCheckState.REQUIRED, proof.getOwnerCheck());
        assertTrue(proof.inForce());
    }

    @Test
    void paper_toString_showsNoEvidence() {
        OwnerProof proof = paper(OwnerCheckState.REQUIRED, evidence(0, null, null));

        assertEquals("OwnerProof[01PROOF REQUIRED]", proof.toString());
        assertEquals("PaperEvidence[hidden]", String.valueOf(proof.evidenceOrNull()));
    }

    private static PaperEvidence evidence(int stops, Instant correctedAt, Instant cancelledAt) {
        return new PaperEvidence("01PARTY", stops, PaperDocumentType.TITLE_CERTIFICATE, LocalDate.of(2020, 5, 4),
                "HS-2026-00001", "Record Holder", "+84990000001", "01SALE", NOW.minusSeconds(60), CheckMethod.CALL,
                List.of(CheckNumber.LEAD_PHONE), "LANDLORD", null, correctedAt, cancelledAt,
                cancelledAt == null ? null : "01MANAGER", cancelledAt == null ? null : "Wrong person", null);
    }

    private static OwnerProof paper(OwnerCheckState check, PaperEvidence evidence) {
        return OwnerProof.loadPaper("01PROOF", "01INTAKE", BINDING, "paper-check-2026-12", NOW, null, null, check,
                "01MANAGER", "Called the landlord", NOW, evidence);
    }

    private static OwnerProof proof() {
        return OwnerProof.create("01PROOF", "01INTAKE", "01REQUEST", BINDING, "01OWNER", "owner-link-2026-11", 2, NOW);
    }

    private static OwnerRequest request() {
        return OwnerRequest.create("01REQUEST", "01INTAKE", "01OWNER", "codehash", "{}", NOW.plusSeconds(60), "01SALE", NOW);
    }
}
