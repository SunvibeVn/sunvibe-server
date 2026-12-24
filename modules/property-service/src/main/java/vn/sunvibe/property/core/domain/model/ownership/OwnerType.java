package vn.sunvibe.property.core.domain.model.ownership;

/** What kind of owner a home has (property-create paper-owner spec 4.3). */
public enum OwnerType {
    /** An account of the system. */
    USER,
    /** The record of a landlord who signs on paper and has no account. */
    PARTY
}
