package vn.sunvibe.property.core.application.command;

/**
 * The own phone of a lead counts as an independent number again, after a release had taken it away; the use case cleans the text
 * (property-create paper-owner spec 7.1).
 *
 * @param proofId         evidence on paper of the lead, in whatever state, that names the landlord
 * @param landlordVersion the version of the landlord record the checker read
 * @param basis           why the number is the lead's own after all
 */
public record LandlordLeadPhoneCommand(String proofId, long landlordVersion, String basis) {

    /** The evidence and the version only: the basis may name somebody. */
    @Override
    public String toString() {
        return "LandlordLeadPhoneCommand[" + proofId + ", " + landlordVersion + "]";
    }
}
