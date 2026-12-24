package vn.sunvibe.property.core.domain.policy.party;

import vn.sunvibe.property.core.domain.model.ownership.OwnerStanding;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyState;
import vn.sunvibe.property.core.domain.model.party.LandlordStandingFacts;

/**
 * Whether a landlord record may be worked with now (property-create paper-owner spec 4.6, 4.9): it is in use, its landlord has
 * not stopped everything, and its phone is known to be no staff phone. A released contact has no phone and waits for a recheck;
 * any other record without a phone closes, and so does a record or a phone that a read left out.
 */
public final class LandlordStandingPolicy {

    private LandlordStandingPolicy() {
    }

    /** @param staffPhoneOrNull null when nobody was asked, or the answer left the phone out */
    public static OwnerStanding of(LandlordStandingFacts factsOrNull, Boolean staffPhoneOrNull) {
        if (factsOrNull == null) {
            return OwnerStanding.UNKNOWN;
        }
        boolean inUse = factsOrNull.state() == LandlordPartyState.ACTIVE && !factsOrNull.discarded();
        boolean contactStands = factsOrNull.phoneOrNull() == null ? factsOrNull.recheckDue()
                : Boolean.FALSE.equals(staffPhoneOrNull);
        return new OwnerStanding(inUse && contactStands, factsOrNull.recheckDue(), factsOrNull.stops());
    }
}
