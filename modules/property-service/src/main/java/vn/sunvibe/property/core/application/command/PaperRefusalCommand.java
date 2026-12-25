package vn.sunvibe.property.core.application.command;

import vn.sunvibe.property.core.domain.model.intake.PaperRefusalReason;

/**
 * Why a checker does not accept the evidence, as sent; the use case cleans the text (property-create paper-owner spec 7.1).
 *
 * @param leadSentBy      who sent the lead: a name of {@code LeadSender}, or {@code NOT_ASKED}
 * @param expectedVersion the version of the intake that holds the evidence
 */
public record PaperRefusalCommand(String proofId, PaperRefusalReason reason, String leadSentBy, String basis,
                                  long expectedVersion) {

    /** The evidence and the version only: the rest is about the landlord. */
    @Override
    public String toString() {
        return "PaperRefusalCommand[" + proofId + ", " + expectedVersion + "]";
    }
}
