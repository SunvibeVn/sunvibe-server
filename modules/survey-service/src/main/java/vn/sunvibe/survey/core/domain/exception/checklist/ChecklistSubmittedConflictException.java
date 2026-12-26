package vn.sunvibe.survey.core.domain.exception.checklist;

import java.io.Serial;

/**
 * A second SUBMITTED revision of one lead and intent cycle reached the database (survey-checklist submission spec I-1):
 * the unique index is the last guard, behind the locks. Two submits of one revision serialise on its row, where the
 * same user's second is answered as a replay (survey-checklist submission spec A-4), and a submit of another visit's
 * revision is read-only once a newer visit exists. A second unmarked PASSED of the cycle ends here too (property-create
 * requalification spec I-1, S-1). The answer is a concurrent modification.
 */
public class ChecklistSubmittedConflictException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public ChecklistSubmittedConflictException(Throwable cause) {
        super("A submitted or current passed revision of this cycle exists.", cause);
    }
}
