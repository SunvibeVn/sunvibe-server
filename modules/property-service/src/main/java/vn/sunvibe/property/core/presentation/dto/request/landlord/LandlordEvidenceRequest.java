package vn.sunvibe.property.core.presentation.dto.request.landlord;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;

import java.time.LocalDate;

/**
 * What staff read on the landlord's paper (property-create paper-owner spec 7.1). Read strictly: a field it does not declare,
 * such as an identity number or a file, is a 400. The use case checks the text and names the field.
 */
public record LandlordEvidenceRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The landlord's name as on the paper, 2 to 100"
                + " characters without a digit")
        @NotNull @Size(max = MAX_TEXT_READ) String fullName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "+84900000000",
                description = "A Vietnamese phone number of 10 digits")
        @NotNull @Size(max = MAX_TEXT_READ) String phone,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull PaperDocumentType documentType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The date on the document, today at the latest")
        @NotNull LocalDate documentDate,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "HS-2026-00012",
                description = "The code of the paper file: HS, the year and five digits")
        @NotNull @Size(max = MAX_TEXT_READ) String fileReference,
        @Schema(nullable = true, description = "The version of the block; null while it has none") Long expectedVersion) {

    /** A cap on what is read: decomposed text is longer than the text that is kept. */
    private static final int MAX_TEXT_READ = 4000;

    /** The version only: the rest is the landlord's. */
    @Override
    public String toString() {
        return "LandlordEvidenceRequest[" + expectedVersion + "]";
    }
}
