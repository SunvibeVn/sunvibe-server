package vn.sunvibe.property.core.application.command;

/**
 * The name and phone that a manager types over those of a landlord whose evidence was accepted; the use case cleans the text
 * (property-create paper-owner spec 7.1).
 *
 * @param proofId            accepted evidence of the lead that names the landlord
 * @param fullNameOrNull     null leaves the name, and one that waits, as they are
 * @param phoneOrNull        as the name
 * @param landlordVersion    the version of the landlord record the manager read
 * @param affectedProperties the number of homes the manager was shown
 * @param deadEndConfirmed   the manager knows that nobody, or no number, may be left for the check
 */
public record LandlordContactChangeCommand(String proofId, String fullNameOrNull, String phoneOrNull, long landlordVersion,
                                           int affectedProperties, boolean deadEndConfirmed) {

    /** The evidence and the version only: the rest is the landlord's. */
    @Override
    public String toString() {
        return "LandlordContactChangeCommand[" + proofId + ", " + landlordVersion + "]";
    }
}
