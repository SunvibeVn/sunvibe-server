package vn.sunvibe.brokerage.core.domain.model.owner;

/** What identifies the landlord of a home or of an agreement (brokerage-agreement BR-4). */
public enum OwnerType {
    /** An account of the platform; the id is its user id. */
    USER,
    /** A landlord record that staff keep for a landlord without an account; the id is the record's. */
    PARTY
}
