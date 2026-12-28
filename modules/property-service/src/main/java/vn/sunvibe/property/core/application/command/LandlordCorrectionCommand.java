package vn.sunvibe.property.core.application.command;

import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;

import java.time.LocalDate;

/**
 * What the paper of a landlord says after all, as a manager typed it over accepted evidence; the use case cleans the text
 * (property-create paper-owner spec 7.1). The landlord stays who they are, so no phone is part of it.
 *
 * @param proofId         the accepted evidence that was wrong
 * @param landlordVersion the version of the landlord record the manager read
 * @param expectedVersion the version of the block
 */
public record LandlordCorrectionCommand(String proofId, String fullName, PaperDocumentType documentType, LocalDate documentDate,
                                        String fileReference, long landlordVersion, long expectedVersion) {

    /** The evidence and the versions only: the rest is the landlord's. */
    @Override
    public String toString() {
        return "LandlordCorrectionCommand[" + proofId + ", " + landlordVersion + ", " + expectedVersion + "]";
    }
}
