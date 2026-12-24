package vn.sunvibe.auth.core.application.usecase.staff;

/**
 * The notices of new work a member of staff gets (acquisition-owner-lead-queue-ui DS-D8), in the order in which they are
 * sent.
 */
public enum StaffNoticeKind {
    /** Leads were given to the person. */
    LEAD_ASSIGNED,
    /** Surveys wait for a review. */
    SURVEY_REVIEW_WAITING,
    /** New leads have no assignee. */
    LEAD_UNASSIGNED
}
