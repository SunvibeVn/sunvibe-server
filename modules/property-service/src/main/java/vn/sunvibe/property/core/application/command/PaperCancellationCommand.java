package vn.sunvibe.property.core.application.command;

/**
 * An acceptance that named the wrong person, as sent; the use case cleans the text (property-create paper-owner spec 7.1).
 *
 * @param landlordVersion the version of the landlord record the checker read
 * @param expectedVersion the version of the intake that holds the evidence
 */
public record PaperCancellationCommand(String proofId, long landlordVersion, String basis, long expectedVersion) {

    /** The evidence and the versions only: the rest is about the landlord. */
    @Override
    public String toString() {
        return "PaperCancellationCommand[" + proofId + ", " + landlordVersion + ", " + expectedVersion + "]";
    }
}
