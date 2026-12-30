package vn.sunvibe.property.core.domain.model.intake;

import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.ContactCheck;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * What staff recorded about a landlord's original document, and what the check left (property-create paper-owner spec 4.3,
 * 4.4). It belongs to an {@link OwnerProof} of the second kind. A component that may be missing ends in {@code OrNull}.
 *
 * @param partyId              the landlord record the evidence names
 * @param partyStops           how often that landlord had stopped everything when the evidence was recorded
 * @param fileReference        where the paper is kept
 * @param nameOnDocumentOrNull what the recorder typed; cleared when the evidence is accepted, or by a job some time after its end
 * @param typedPhoneOrNull     as the name, and always together with it
 * @param numbersUsed          the numbers a checker called, in the order of {@link CheckNumber}; empty without a call
 * @param leadSentByOrNull     who sent the lead by the landlord's word: a name of {@code LeadSender}, or {@code NOT_ASKED}
 * @param correctedAtOrNull    when a corrected copy took the place of this evidence
 * @param cancelledAtOrNull    when its acceptance was cancelled: it never counts again
 */
public record PaperEvidence(String partyId, int partyStops, PaperDocumentType documentType, LocalDate documentDate,
                            String fileReference, String nameOnDocumentOrNull, String typedPhoneOrNull,
                            String recordedByUserId, Instant recordedAt, CheckMethod checkMethodOrNull,
                            List<CheckNumber> numbersUsed, String leadSentByOrNull,
                            PaperRefusalReason refusalReasonOrNull, Instant correctedAtOrNull, Instant cancelledAtOrNull,
                            String cancelledByUserIdOrNull, String cancelBasisOrNull, Instant typedClearedAtOrNull) {

    public PaperEvidence {
        numbersUsed = numbersUsed.stream().sorted().toList();
    }

    /** Whether the typed name and phone are there and no check, correction or cancellation has left anything. */
    boolean asTyped() {
        return nameOnDocumentOrNull != null && typedPhoneOrNull != null && typedClearedAtOrNull == null
                && checkMethodOrNull == null && numbersUsed.isEmpty() && leadSentByOrNull == null
                && refusalReasonOrNull == null && correctedAtOrNull == null && cancelledAtOrNull == null
                && cancelledByUserIdOrNull == null && cancelBasisOrNull == null;
    }

    /** As a checker accepted it; the mark of what the daily job cleared stays empty. */
    PaperEvidence accepted(ContactCheck check) {
        return new PaperEvidence(partyId, partyStops, documentType, documentDate, fileReference, null, null, recordedByUserId,
                recordedAt, check.method(), List.copyOf(check.numbersUsed()), check.leadSentBy().name(), null, correctedAtOrNull,
                cancelledAtOrNull, cancelledByUserIdOrNull, cancelBasisOrNull, typedClearedAtOrNull);
    }

    PaperEvidence refused(PaperRefusalReason reason, String leadSentBy) {
        return new PaperEvidence(partyId, partyStops, documentType, documentDate, fileReference, nameOnDocumentOrNull,
                typedPhoneOrNull, recordedByUserId, recordedAt, checkMethodOrNull, numbersUsed, leadSentBy, reason,
                correctedAtOrNull, cancelledAtOrNull, cancelledByUserIdOrNull, cancelBasisOrNull, typedClearedAtOrNull);
    }

    PaperEvidence corrected(Instant now) {
        return new PaperEvidence(partyId, partyStops, documentType, documentDate, fileReference, nameOnDocumentOrNull,
                typedPhoneOrNull, recordedByUserId, recordedAt, checkMethodOrNull, numbersUsed, leadSentByOrNull,
                refusalReasonOrNull, now, cancelledAtOrNull, cancelledByUserIdOrNull, cancelBasisOrNull, typedClearedAtOrNull);
    }

    PaperEvidence cancelled(String userId, String basis, Instant now) {
        return new PaperEvidence(partyId, partyStops, documentType, documentDate, fileReference, nameOnDocumentOrNull,
                typedPhoneOrNull, recordedByUserId, recordedAt, checkMethodOrNull, numbersUsed, leadSentByOrNull,
                refusalReasonOrNull, correctedAtOrNull, now, userId, basis, typedClearedAtOrNull);
    }

    /** Without what the recorder typed; the name and the phone go together. */
    PaperEvidence typedCleared(Instant now) {
        return new PaperEvidence(partyId, partyStops, documentType, documentDate, fileReference, null, null, recordedByUserId,
                recordedAt, checkMethodOrNull, numbersUsed, leadSentByOrNull, refusalReasonOrNull, correctedAtOrNull,
                cancelledAtOrNull, cancelledByUserIdOrNull, cancelBasisOrNull, now);
    }

    /** Nothing of the paper, the landlord or the staff is ever printed. */
    @Override
    public String toString() {
        return "PaperEvidence[hidden]";
    }
}
