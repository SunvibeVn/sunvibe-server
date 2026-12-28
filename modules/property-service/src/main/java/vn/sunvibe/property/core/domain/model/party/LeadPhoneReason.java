package vn.sunvibe.property.core.domain.model.party;

/** Why the phone of a lead is no independent number for a check (property-create paper-owner spec 4.4, 7.2). */
public enum LeadPhoneReason {
    NO_ANSWER,
    STAFF_PHONE,
    STAFF_SENT_LEAD,
    DROPPED,
    /** Of a recheck alone: the lead had no evidence of the landlord accepted before the contact changed. */
    NO_EARLIER_EVIDENCE
}
