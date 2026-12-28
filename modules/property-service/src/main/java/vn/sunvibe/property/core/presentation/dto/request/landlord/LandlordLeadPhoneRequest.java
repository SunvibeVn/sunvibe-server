package vn.sunvibe.property.core.presentation.dto.request.landlord;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * The own phone of a lead counts as an independent number again (property-create paper-owner spec 7.1). Read strictly: a field it
 * does not declare is a 400. The use case checks the text and names the field.
 */
public record LandlordLeadPhoneRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Evidence on paper of this lead that names the landlord,"
                + " accepted or not")
        @NotNull @Pattern(regexp = PaperCheckRequest.ID_ALPHABET) @Size(min = 1, max = PaperCheckRequest.ID_LENGTH) String proofId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The version of the landlord's record as the caller read"
                + " it")
        @NotNull Long landlordVersion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Why the number is the lead's own after all, at most 2000"
                + " characters and without an identity number")
        @NotNull @Size(max = PaperCheckRequest.MAX_TEXT_READ) String basis) {

    /** The evidence and the version only: the basis may name somebody. */
    @Override
    public String toString() {
        return "LandlordLeadPhoneRequest[" + proofId + ", " + landlordVersion + "]";
    }
}
