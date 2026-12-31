package vn.sunvibe.property.core.domain.policy.intake;

import vn.sunvibe.property.core.domain.model.intake.ConfirmationHolder;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationAnswer;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationReply;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.intake.PaperRefusalReason;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.ContactCheck;
import vn.sunvibe.property.core.domain.model.party.LeadSender;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** The confirmations of accounts and the evidence on paper of one lead, with what its landlord said; times are minutes. */
final class LeadProofs {

    private static final ProofBinding BINDING = new ProofBinding("01LEAD", 1, "01CHECKLIST", "scope");
    static final String A = "01RECORDA";
    static final String B = "01RECORDB";
    static final String U = "01USERU";
    static final String V = "01USERV";
    private static final String RECORDER = "01SALE";
    static final String MANAGER = "01MANAGER";

    private LeadProofs() {
    }

    static Instant at(int minute) {
        return Instant.parse("2026-12-30T01:00:00Z").plusSeconds(60L * minute);
    }

    static OwnerProof account(String id, String userId, int confirmed) {
        return OwnerProof.create(id, "01INTAKE", "01REQUEST" + id, BINDING, userId, "statement", 0, at(confirmed));
    }

    static OwnerProof started(OwnerProof proof, int minute) {
        proof.startCheck("hash", at(minute + 10), MANAGER, "a basis", at(minute));
        return proof;
    }

    static OwnerProof checked(OwnerProof proof, int minute) {
        started(proof, minute - 1).checkDone(at(minute));
        return proof;
    }

    static OwnerProof refused(OwnerProof proof, int minute) {
        proof.refuse(MANAGER, "a basis", at(minute));
        return proof;
    }

    static OwnerProof waiting(String id, String record, int recorded) {
        return OwnerProof.recorded(id, "01INTAKE", BINDING, new PaperEvidence(record, 0, PaperDocumentType.TITLE_CERTIFICATE,
                LocalDate.of(2026, 1, 2), "a file", "Landlord One", "+84900000001", RECORDER, at(recorded), null, List.of(), null,
                null, null, null, null, null, null));
    }

    static OwnerProof accepted(String id, String record, int recorded, int checked) {
        OwnerProof proof = waiting(id, record, recorded);
        proof.acceptEvidence(new ContactCheck(at(checked), CheckMethod.CALL, Set.of(CheckNumber.LEAD_PHONE), LeadSender.LANDLORD,
                "questions"), MANAGER, "a basis", at(checked));
        return proof;
    }

    static OwnerProof refused(String id, String record, int recorded, int checked, PaperRefusalReason reason) {
        OwnerProof proof = waiting(id, record, recorded);
        proof.refuseEvidence(reason, "NOT_ASKED", MANAGER, "a basis", at(checked));
        return proof;
    }

    static OwnerProof cancelled(String id, String record, int recorded, int checked, int cancelled) {
        OwnerProof proof = accepted(id, record, recorded, checked);
        proof.cancelAcceptance(MANAGER, "a basis", at(cancelled));
        return proof;
    }

    static OldConfirmationAnswer yes(long id, String proofId, int called, int stored) {
        return answer(id, proofId, OldConfirmationReply.AGREED, at(called), stored);
    }

    static OldConfirmationAnswer no(long id, String proofId, int called, int stored) {
        return answer(id, proofId, OldConfirmationReply.NOT_AGREED, at(called), stored);
    }

    static OldConfirmationAnswer doubt(long id, String proofId, int stored) {
        return answer(id, proofId, OldConfirmationReply.IN_DOUBT, null, stored);
    }

    static OldConfirmationAnswer answer(long id, String proofId, OldConfirmationReply reply, Instant called, int stored) {
        return new OldConfirmationAnswer(id, "01LEAD", proofId, reply, ConfirmationHolder.NOT_KNOWN, called,
                called == null ? null : CheckMethod.CALL, called == null ? List.of() : List.of(CheckNumber.LEAD_PHONE),
                called == null ? "NOT_ASKED" : "LANDLORD", "questions", "a basis", MANAGER, at(stored));
    }
}
