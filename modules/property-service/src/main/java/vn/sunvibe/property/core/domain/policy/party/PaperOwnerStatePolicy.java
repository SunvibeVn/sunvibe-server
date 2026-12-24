package vn.sunvibe.property.core.domain.policy.party;

import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.party.PaperOwnerState;

/**
 * The table of property-create paper-owner spec 5.3 (US-11 AC-4, BR-27). What is known about the landlord counts only for
 * evidence that was accepted and is in force; before that the assignee reads the same for a landlord who is new, known,
 * stopped or being checked again.
 */
public final class PaperOwnerStatePolicy {

    private PaperOwnerStatePolicy() {
    }

    /**
     * @param latestPaperOfRowOrNull the latest evidence on paper of the lead's current row; null without a current row or
     *                               without evidence on it
     * @param recordStopped          the landlord has stopped everything and nothing was accepted since
     * @param recheckDue             the landlord's contact has to be checked again
     * @param standing               the evidence is accepted and live
     * @param keptByCompletedRow     a completed row names this evidence, and it is accepted and live
     */
    public record StateFacts(OwnerProof latestPaperOfRowOrNull, boolean recordStopped, boolean recheckDue, boolean standing,
                             boolean keptByCompletedRow) {
    }

    /** First match wins. */
    public static PaperOwnerState of(StateFacts facts) {
        OwnerProof latest = facts.latestPaperOfRowOrNull();
        if (latest == null) {
            return PaperOwnerState.NONE;
        }
        if (latest.getOwnerCheck() == OwnerCheckState.REFUSED) {
            return PaperOwnerState.REFUSED;
        }
        if (latest.getOwnerCheck() == OwnerCheckState.REQUIRED && latest.inForce()) {
            return PaperOwnerState.CHECK_REQUIRED;
        }
        if (latest.getWithdrawnAt() != null) {
            return PaperOwnerState.WITHDRAWN;
        }
        if (!latest.accepted() || !latest.inForce()) {
            return PaperOwnerState.NONE;
        }
        if (facts.recordStopped()) {
            return PaperOwnerState.STOPPED;
        }
        if (facts.recheckDue()) {
            return PaperOwnerState.RECHECK_REQUIRED;
        }
        return facts.standing() || facts.keptByCompletedRow() ? PaperOwnerState.CHECKED : PaperOwnerState.PROPERTY_PAUSED;
    }
}
