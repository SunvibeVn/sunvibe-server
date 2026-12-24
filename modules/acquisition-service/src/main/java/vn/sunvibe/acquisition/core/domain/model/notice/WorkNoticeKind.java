package vn.sunvibe.acquisition.core.domain.model.notice;

/** What new work is (acquisition-owner-lead-queue-ui DS-D8), in the order in which it is announced (DS-D15). */
public enum WorkNoticeKind {
    /** A lead was given to a person, by the system or by a colleague. */
    LEAD_ASSIGNED,
    /** A survey waits for a review. */
    SURVEY_REVIEW_WAITING,
    /** A new lead that nobody holds. */
    LEAD_UNASSIGNED
}
