package vn.sunvibe.property.core.domain.model.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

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
