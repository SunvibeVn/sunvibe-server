package vn.sunvibe.property.core.domain.model.party;

/** Whether a landlord record may be worked with (property-create paper-owner spec 4.2). */
public enum LandlordPartyState {
    ACTIVE,
    /** The landlord stopped everything: no property of the record is advertised or worked on. */
    STOPPED
}
