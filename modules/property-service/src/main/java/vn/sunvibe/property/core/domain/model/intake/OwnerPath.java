package vn.sunvibe.property.core.domain.model.intake;

/** How an intake learns who owns the home (property-create paper-owner spec 4.8). */
public enum OwnerPath {
    /** The owner's account confirms, and a manager checks it. */
    ACCOUNT,
    /** Staff record what the landlord's paper says, and an independent colleague checks it. */
    PAPER
}
