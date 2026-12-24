package vn.sunvibe.property.core.domain.policy.party;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.ownership.OwnerStanding;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyState;
import vn.sunvibe.property.core.domain.model.party.LandlordStandingFacts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Whether a landlord record may be worked with (property-create paper-owner spec 4.6, 4.9). */
class LandlordStandingPolicyTest {

    private static final String PHONE = "+84837000001";

    @Test
    void active_usable() {
        OwnerStanding standing = of(LandlordPartyState.ACTIVE, false, PHONE, false, false);

        assertEquals(new OwnerStanding(true, false, 4), standing);
        assertTrue(standing.usable());
    }

    @Test
    void stopped_notEligible() {
        assertEquals(new OwnerStanding(false, false, 4), of(LandlordPartyState.STOPPED, false, PHONE, false, false));
        assertEquals(new OwnerStanding(false, true, 4), of(LandlordPartyState.STOPPED, true, PHONE, false, false),
                "a recheck stays due beside a stop");
        assertFalse(of(LandlordPartyState.STOPPED, false, PHONE, false, false).usable());
    }

    @Test
    void discarded_notEligible() {
        assertEquals(new OwnerStanding(false, false, 4), of(LandlordPartyState.ACTIVE, false, PHONE, true, false));
    }

    @Test
    void staffPhoneOrNoAnswer_notEligible() {
        assertEquals(new OwnerStanding(false, false, 4), of(LandlordPartyState.ACTIVE, false, PHONE, false, true));
        assertEquals(new OwnerStanding(false, false, 4), of(LandlordPartyState.ACTIVE, false, PHONE, false, null));
        assertEquals(new OwnerStanding(false, true, 4), of(LandlordPartyState.ACTIVE, true, PHONE, false, null));
    }

    @Test
    void recheckMark_eligibleNotUsable() {
        OwnerStanding standing = of(LandlordPartyState.ACTIVE, true, PHONE, false, false);

        assertEquals(new OwnerStanding(true, true, 4), standing);
        assertFalse(standing.usable());
    }

    /** A released contact has no phone and carries the mark; anybody else without a phone closes. */
    @Test
    void noPhone_withMarkDue_withoutMarkNotEligible() {
        assertEquals(new OwnerStanding(true, true, 4), of(LandlordPartyState.ACTIVE, true, null, false, null));
        assertEquals(new OwnerStanding(false, false, 4), of(LandlordPartyState.ACTIVE, false, null, false, null));
    }

    @Test
    void missingRecord_unknown() {
        assertEquals(OwnerStanding.UNKNOWN, LandlordStandingPolicy.of(null, false));
        assertEquals(new OwnerStanding(false, false, -1), OwnerStanding.UNKNOWN);
        assertFalse(OwnerStanding.UNKNOWN.usable());
    }

    private static OwnerStanding of(LandlordPartyState state, boolean recheckDue, String phone, boolean discarded,
                                    Boolean staffPhone) {
        return LandlordStandingPolicy.of(new LandlordStandingFacts("01RECORD", state, 4, recheckDue, phone, discarded),
                staffPhone);
    }
}
