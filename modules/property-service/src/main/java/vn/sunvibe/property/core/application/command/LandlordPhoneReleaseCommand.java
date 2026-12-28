package vn.sunvibe.property.core.application.command;

/**
 * A landlord whose evidence was accepted gives up the phone, so that somebody else can have it; the use case cleans the text
 * (property-create paper-owner spec 7.1).
 *
 * @param proofId            accepted evidence of the lead that names the landlord
 * @param landlordVersion    the version of the landlord record the manager read
 * @param affectedProperties the number of homes the manager was shown
 * @param basis              what the manager heard or saw
 * @param deadEndConfirmed   the manager knows that nobody, or no number, may be left for the check
 */
public record LandlordPhoneReleaseCommand(String proofId, long landlordVersion, int affectedProperties, String basis,
                                          boolean deadEndConfirmed) {

    /** The evidence and the version only: the basis may name somebody. */
    @Override
    public String toString() {
        return "LandlordPhoneReleaseCommand[" + proofId + ", " + landlordVersion + "]";
    }
}
