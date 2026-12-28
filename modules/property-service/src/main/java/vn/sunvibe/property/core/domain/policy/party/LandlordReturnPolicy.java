package vn.sunvibe.property.core.domain.policy.party;

import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.policy.intake.UnitStopPolicy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Whether a landlord who comes back is asked if a home is still to be let, and what a check has to say then (property-create
 * paper-owner spec 4.4; property-create BR-26). A correction is no word of the landlord, so it asks nothing.
 */
public final class LandlordReturnPolicy {

    private LandlordReturnPolicy() {
    }

    /** The landlord withdrew what this proof says, or has stopped everything since it was made. */
    public static boolean ended(OwnerProof named, int recordStops) {
        return named.getWithdrawnAt() != null || named.isPaper() && !named.sameCounter(recordStops);
    }

    /**
     * Whether a home is stopped: what the latest result of some lead on it names has ended, and no later check of the landlord
     * brought the home back.
     *
     * @param record      the landlord record that has the home
     * @param recordStops how often the landlord has stopped everything
     * @param named       what the latest result of each lead on the home names
     * @param accepted    the accepted proofs of these leads
     */
    public static boolean stopped(OwnerRef record, int recordStops, Collection<OwnerProof> named, Collection<OwnerProof> accepted) {
        Instant laterCheck = UnitStopPolicy.laterCheckAt(record, recordStops, accepted);
        return named.stream().filter(proof -> ended(proof, recordStops)).anyMatch(proof -> laterCheck == null
                || proof.getWithdrawnAt() != null && !laterCheck.isAfter(proof.getWithdrawnAt()));
    }

    /**
     * What an acceptance says about a stopped home.
     *
     * @param ownHomeStopped the home of the lead's result is stopped; the checker names no other one then
     * @param codeSent       the body names a home
     * @param codeOfStopped  it is a stopped home that the lead may speak of
     * @param stillWanted    whether the landlord wants it let; null when the body does not say
     */
    public record Statement(boolean ownHomeStopped, boolean codeSent, boolean codeOfStopped, Boolean stillWanted) {
    }

    /** The fields that are missing or say something nobody asked, in the order of the body. */
    public static List<String> violations(Statement statement) {
        List<String> fields = new ArrayList<>(2);
        boolean homeMeant = statement.ownHomeStopped() || statement.codeOfStopped();
        if (statement.codeSent() && (statement.ownHomeStopped() || !statement.codeOfStopped())) {
            fields.add("stoppedPropertyCode");
        }
        boolean unknownHome = statement.codeSent() && !homeMeant;
        if (!unknownHome && homeMeant != (statement.stillWanted() != null)) {
            fields.add("stillWantsAdvertising");
        }
        return List.copyOf(fields);
    }
}
