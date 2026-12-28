package vn.sunvibe.property.core.domain.model.party;

/** How somebody independent ends the wait for a check of a landlord's contact (property-create paper-owner spec 4.6). */
public enum ContactCheckOutcome {
    /** The values that wait are right and take the place of the stored ones. */
    NEW_CONTACT,
    /** The stored values are right; what waits is dropped. */
    CHECKED_CONTACT,
    /** No check: the landlord said that staff sent this lead, so its number does not count again. The contact waits on. */
    STAFF_SENT_LEAD
}
