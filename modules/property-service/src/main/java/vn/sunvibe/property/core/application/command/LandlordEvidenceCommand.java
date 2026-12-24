package vn.sunvibe.property.core.application.command;

import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;

import java.time.LocalDate;

/**
 * What the assignee read on the landlord's paper, as typed; the use case cleans the text (property-create paper-owner spec
 * 7.1). The version is that of the block; null while the lead has no current row.
 */
public record LandlordEvidenceCommand(String fullName, String phone, PaperDocumentType documentType, LocalDate documentDate,
                                      String fileReference, Long expectedVersion) {

    /** The version only: the rest is the landlord's. */
    @Override
    public String toString() {
        return "LandlordEvidenceCommand[" + expectedVersion + "]";
    }
}
