package vn.sunvibe.property.core.domain.model.party;

/**
 * What the standing of a landlord record is read from (property-create paper-owner spec 4.9): no name and no pending value.
 *
 * @param stops       how often the landlord has stopped everything
 * @param recheckDue  the contact has to be checked again
 * @param phoneOrNull the phone in use; null after a release, or once forgotten
 * @param discarded   the record is not used
 */
public record LandlordStandingFacts(String id, LandlordPartyState state, int stops, boolean recheckDue, String phoneOrNull,
                                    boolean discarded) {

    /** Its text shows neither the id nor the phone. */
    @Override
    public String toString() {
        return "LandlordStandingFacts[hidden]";
    }
}
