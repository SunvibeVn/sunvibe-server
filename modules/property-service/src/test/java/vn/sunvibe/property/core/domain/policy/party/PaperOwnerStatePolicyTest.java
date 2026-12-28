package vn.sunvibe.property.core.domain.policy.party;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.intake.PaperRefusalReason;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.PaperOwnerState;
import vn.sunvibe.property.core.domain.policy.party.PaperOwnerStatePolicy.StateFacts;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.property.core.domain.model.intake.OwnerCheckState.DONE;
import static vn.sunvibe.property.core.domain.model.intake.OwnerCheckState.REFUSED;
import static vn.sunvibe.property.core.domain.model.intake.OwnerCheckState.REQUIRED;

/** The table of property-create paper-owner spec 5.3: each line, and each pair of lines that can match together. */
class PaperOwnerStatePolicyTest {

    private static final Instant NOW = Instant.parse("2026-12-24T02:00:00Z");

    private static OwnerProof proof(OwnerCheckState check, Instant withdrawnAt, Instant voidedAt, Instant cancelledAt) {
        boolean checked = check != REQUIRED;
        PaperEvidence evidence = new PaperEvidence("01PARTY", 0, PaperDocumentType.TITLE_CERTIFICATE, LocalDate.of(2020, 5, 4),
                "HS-2026-00012", checked ? null : "Landlord One", checked ? null : "+84900000001", "01SALE", NOW,
                check == DONE ? CheckMethod.IN_PERSON : null, List.of(), checked ? "LANDLORD" : null,
                check == REFUSED ? PaperRefusalReason.PHONE_OUTDATED : null, null, cancelledAt,
                cancelledAt == null ? null : "01MANAGER", cancelledAt == null ? null : "Wrong person", null);
        return OwnerProof.loadPaper("01PROOF", "01INTAKE", new ProofBinding("01LEAD", 1, "01CHECKLIST", "scope"),
                check == DONE ? "paper-check-2026-12" : null, check == DONE ? NOW : null, withdrawnAt, voidedAt, check,
                checked ? "01MANAGER" : null, checked ? "A basis" : null, checked ? NOW : null, evidence);
    }

    private static void assertState(PaperOwnerState expected, OwnerProof proofOrNull, boolean stopped, boolean recheck,
                                    boolean held) {
        assertEquals(expected, PaperOwnerStatePolicy.of(new StateFacts(proofOrNull, stopped, recheck, held)));
    }

    /** Whatever is known about the record, with this evidence the answer is the same. */
    private static void assertWhateverTheRecord(PaperOwnerState expected, OwnerProof proofOrNull) {
        for (int facts = 0; facts < 8; facts++) {
            assertState(expected, proofOrNull, (facts & 1) != 0, (facts & 2) != 0, (facts & 4) != 0);
        }
    }

    @Test
    void of_eachRow_firstMatchWins() {
        assertWhateverTheRecord(PaperOwnerState.NONE, null);
        assertWhateverTheRecord(PaperOwnerState.REFUSED, proof(REFUSED, null, NOW, null));
        assertWhateverTheRecord(PaperOwnerState.REFUSED, proof(REFUSED, NOW, NOW, null));
        assertWhateverTheRecord(PaperOwnerState.CHECK_REQUIRED, proof(REQUIRED, null, null, null));
        assertWhateverTheRecord(PaperOwnerState.WITHDRAWN, proof(REQUIRED, NOW, null, null));
        assertWhateverTheRecord(PaperOwnerState.WITHDRAWN, proof(DONE, NOW, null, null));
        assertWhateverTheRecord(PaperOwnerState.WITHDRAWN, proof(DONE, NOW, NOW, NOW));
        assertWhateverTheRecord(PaperOwnerState.NONE, proof(REQUIRED, null, NOW, null));
        assertWhateverTheRecord(PaperOwnerState.NONE, proof(DONE, null, NOW, null));
        assertWhateverTheRecord(PaperOwnerState.NONE, proof(DONE, null, NOW, NOW));

        OwnerProof accepted = proof(DONE, null, null, null);
        for (int facts = 0; facts < 4; facts++) {
            assertState(PaperOwnerState.STOPPED, accepted, true, (facts & 1) != 0, (facts & 2) != 0);
        }
        assertState(PaperOwnerState.RECHECK_REQUIRED, accepted, false, true, false);
        assertState(PaperOwnerState.RECHECK_REQUIRED, accepted, false, true, true);
        assertState(PaperOwnerState.PROPERTY_PAUSED, accepted, false, false, false);
        assertState(PaperOwnerState.CHECKED, accepted, false, false, true);
    }

    private static void assertAfterAnAnswer(PaperOwnerState expected, OwnerProof proofOrNull) {
        assertEquals(expected, PaperOwnerStatePolicy.of(new StateFacts(proofOrNull, false, false, true, true)));
    }

    /** A manager's answer ended the evidence: whoever ended it another way, or refused or cancelled it, comes first. */
    @Test
    void caseAnswered_betweenWithdrawnAndNone() {
        assertAfterAnAnswer(PaperOwnerState.CASE_ANSWERED, proof(REQUIRED, null, NOW, null));
        assertAfterAnAnswer(PaperOwnerState.CASE_ANSWERED, proof(DONE, null, NOW, null));

        assertAfterAnAnswer(PaperOwnerState.NONE, null);
        assertAfterAnAnswer(PaperOwnerState.REFUSED, proof(REFUSED, null, NOW, null));
        assertAfterAnAnswer(PaperOwnerState.WITHDRAWN, proof(REQUIRED, NOW, NOW, null));
        assertAfterAnAnswer(PaperOwnerState.WITHDRAWN, proof(DONE, NOW, null, null));
        assertAfterAnAnswer(PaperOwnerState.NONE, proof(DONE, null, NOW, NOW));
        assertAfterAnAnswer(PaperOwnerState.CHECK_REQUIRED, proof(REQUIRED, null, null, null));
        assertAfterAnAnswer(PaperOwnerState.CHECKED, proof(DONE, null, null, null));
    }

    private static void assertStoppedByAccount(PaperOwnerState expected, OwnerProof proof, boolean stopped, boolean recheck,
                                               boolean endedByAnswer) {
        for (boolean held : List.of(true, false)) {
            assertEquals(expected, PaperOwnerStatePolicy.of(new StateFacts(proof, stopped, recheck, held, endedByAnswer, true)));
        }
    }

    /** Read as if nobody had withdrawn it, but never as checked: the assignee reads a paused home and nothing of the account. */
    @Test
    void stoppedByAccountOnly_readWithoutItsStamp() {
        OwnerProof accepted = proof(DONE, NOW, null, null);
        assertStoppedByAccount(PaperOwnerState.PROPERTY_PAUSED, accepted, false, false, false);
        assertStoppedByAccount(PaperOwnerState.RECHECK_REQUIRED, accepted, false, true, false);
        assertStoppedByAccount(PaperOwnerState.STOPPED, accepted, true, false, false);
        assertStoppedByAccount(PaperOwnerState.STOPPED, accepted, true, true, false);

        for (int facts = 0; facts < 4; facts++) {
            boolean stopped = (facts & 1) != 0;
            boolean recheck = (facts & 2) != 0;
            assertStoppedByAccount(PaperOwnerState.CASE_ANSWERED, proof(DONE, NOW, NOW, null), stopped, recheck, true);
            assertStoppedByAccount(PaperOwnerState.NONE, proof(DONE, NOW, NOW, null), stopped, recheck, false);
            assertStoppedByAccount(PaperOwnerState.NONE, proof(DONE, NOW, NOW, NOW), stopped, recheck, true);
        }
    }

    /** An answer that ended the evidence before still shows; what staff withdrew was not ended by one. */
    @Test
    void answerCanHaveEnded_stampOfAnAccountAlone() {
        assertTrue(PaperOwnerStatePolicy.answerCanHaveEnded(proof(DONE, NOW, NOW, null), true));
        assertFalse(PaperOwnerStatePolicy.answerCanHaveEnded(proof(DONE, NOW, NOW, null), false));
        assertFalse(PaperOwnerStatePolicy.answerCanHaveEnded(proof(DONE, NOW, null, null), true));
        assertFalse(PaperOwnerStatePolicy.answerCanHaveEnded(proof(DONE, NOW, NOW, NOW), true));
    }
}
