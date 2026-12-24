package vn.sunvibe.property.core.application.service.intake;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;

/** Which proof stands for the result that names it (property-create paper-owner spec 4.7, 4.9). */
class IntakeReadinessTest {

    private static final Instant T0 = Instant.parse("2026-12-01T03:00:00Z");
    private static final OwnerRef RECORD = OwnerRef.party("01RECORD");

    @Test
    void proofStands_correctedEvidence_falseWithOrWithoutAVoid() {
        assertTrue(stands(null, null));

        assertFalse(stands(T0, T0));
        assertFalse(stands(T0, null));
    }

    private static boolean stands(Instant correctedAt, Instant voidedAt) {
        OwnerProof proof = OwnerProof.loadPaper("01PROOF", "01INTAKE", new ProofBinding("01LEAD", 1, "01CHECKLIST", "scope"),
                "paper-check-2026-12", T0, null, voidedAt, OwnerCheckState.DONE, "01MANAGER", "Met the landlord", T0,
                new PaperEvidence(RECORD.id(), 0, PaperDocumentType.TITLE_CERTIFICATE, LocalDate.of(2020, 5, 4),
                        "HS-2026-00001", null, null, "01SALE", T0, CheckMethod.IN_PERSON, List.of(), "LANDLORD", null,
                        correctedAt, null, null, null, T0));
        return IntakeReadiness.proofStands(proof, RECORD, owner -> 0);
    }
}
