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
     * @param held                   the evidence is accepted and live, and no stop of the home behind its call takes it away
     * @param endedByAnswer          a manager's answer about the two owners of a case ended this evidence (spec 4.10)
     * @param stoppedByAccountOnly   accepted evidence whose withdrawal nobody of the staff recorded: it reads as if there were
     *                               none, and as a paused home where it would read as checked (PL-48)
     */
    public record StateFacts(OwnerProof latestPaperOfRowOrNull, boolean recordStopped, boolean recheckDue, boolean held,
                             boolean endedByAnswer, boolean stoppedByAccountOnly) {

        /** Evidence that no account stopped. */
        public StateFacts(OwnerProof latestPaperOfRowOrNull, boolean recordStopped, boolean recheckDue, boolean held,
                          boolean endedByAnswer) {
            this(latestPaperOfRowOrNull, recordStopped, recheckDue, held, endedByAnswer, false);
        }

        /** Evidence that no answer ended either. */
        public StateFacts(OwnerProof latestPaperOfRowOrNull, boolean recordStopped, boolean recheckDue, boolean held) {
            this(latestPaperOfRowOrNull, recordStopped, recheckDue, held, false);
        }
    }

    /**
     * Whether an answer can be what ended this evidence: it is voided, and nobody refused, withdrew or cancelled it. An account
     * alone withdraws what an answer had ended before.
     */
    public static boolean answerCanHaveEnded(OwnerProof evidence, boolean stoppedByAccountOnly) {
        return evidence.getVoidedAt() != null && evidence.getOwnerCheck() != OwnerCheckState.REFUSED
                && !withdrawn(evidence, stoppedByAccountOnly) && evidence.evidenceOrNull().cancelledAtOrNull() == null;
    }

    private static boolean withdrawn(OwnerProof evidence, boolean stoppedByAccountOnly) {
        return evidence.getWithdrawnAt() != null && !stoppedByAccountOnly;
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
        if (withdrawn(latest, facts.stoppedByAccountOnly())) {
            return PaperOwnerState.WITHDRAWN;
        }
        if (facts.endedByAnswer() && answerCanHaveEnded(latest, facts.stoppedByAccountOnly())) {
            return PaperOwnerState.CASE_ANSWERED;
        }
        if (!latest.accepted() || latest.getVoidedAt() != null) {
            return PaperOwnerState.NONE;
        }
        if (facts.recordStopped()) {
            return PaperOwnerState.STOPPED;
        }
        if (facts.recheckDue()) {
            return PaperOwnerState.RECHECK_REQUIRED;
        }
        return facts.held() && !facts.stoppedByAccountOnly() ? PaperOwnerState.CHECKED : PaperOwnerState.PROPERTY_PAUSED;
    }
}
