package vn.sunvibe.property.core.domain.model.party;

/** What the assignee of a lead is told about its evidence on paper (property-create paper-owner spec 5.3). */
public enum PaperOwnerState {
    /** No evidence that counts. */
    NONE,
    /** The checker did not accept it; the reason says what to do. */
    REFUSED,
    /** Recorded and not checked yet, whatever else is known about the landlord. */
    CHECK_REQUIRED,
    WITHDRAWN,
    STOPPED,
    /** The landlord's contact has to be checked again. */
    RECHECK_REQUIRED,
    /** Accepted, but it no longer stands: record again. */
    PROPERTY_PAUSED,
    CHECKED,
    /** An answer of a manager in a duplicate case ended the evidence (property-create paper-owner spec 4.10). */
    CASE_ANSWERED
}
