package vn.sunvibe.property.core.domain.model.ownership;

/**
 * Whether an owner may be worked with now, and the counter that their live proofs carry (property-create paper-owner spec 4.1,
 * 4.9).
 *
 * @param eligible   the account may sign in and holds no staff role; the landlord record is in use, not stopped, and its phone
 *                   is no staff phone
 * @param recheckDue the contact of the record has to be checked again; never for an account
 * @param counter    the account's losses of sign-in, or the record's stops; negative when it is not known
 */
public record OwnerStanding(boolean eligible, boolean recheckDue, int counter) {

    /** An owner that is not known, or one that a read left out. */
    public static final OwnerStanding UNKNOWN = new OwnerStanding(false, false, -1);

    /** The only question a stop or a gate asks: eligible, and no recheck due. */
    public boolean usable() {
        return eligible && !recheckDue;
    }
}
