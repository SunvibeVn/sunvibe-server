package vn.sunvibe.property.core.presentation.dto.request.landlord;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;

import java.time.LocalDate;

/**
 * What a manager reads on the paper of a landlord whose evidence was accepted with an error (property-create paper-owner spec
 * 7.1). Read strictly: a field it does not declare is a 400, a phone too, because the landlord stays the same person. The use
 * case checks the text and names the field.
 */
public record LandlordCorrectionRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The accepted evidence that is corrected")
        @NotNull @Pattern(regexp = PaperCheckRequest.ID_ALPHABET) @Size(min = 1, max = PaperCheckRequest.ID_LENGTH) String proofId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The landlord's name as on the paper, 2 to 100"
                + " characters without a digit")
        @NotNull @Size(max = PaperCheckRequest.MAX_TEXT_READ) String fullName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull PaperDocumentType documentType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The date on the document, today at the latest")
        @NotNull LocalDate documentDate,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "HS-2026-00012",
                description = "The code of the paper file: HS, the year and five digits")
        @NotNull @Size(max = PaperCheckRequest.MAX_TEXT_READ) String fileReference,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The version of the landlord's record as the caller read"
                + " it")
        @NotNull Long landlordVersion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The version of the block") @NotNull Long expectedVersion) {

    /** The evidence and the versions only: the rest is the landlord's. */
    @Override
    public String toString() {
        return "LandlordCorrectionRequest[" + proofId + ", " + landlordVersion + ", " + expectedVersion + "]";
    }
}
