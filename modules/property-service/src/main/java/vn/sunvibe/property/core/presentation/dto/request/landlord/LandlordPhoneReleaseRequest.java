package vn.sunvibe.property.core.presentation.dto.request.landlord;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * A landlord whose evidence was accepted gives up the phone (property-create paper-owner spec 7.1). Read strictly: a field it does
 * not declare is a 400. The use case checks the text and names the field.
 */
public record LandlordPhoneReleaseRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Accepted evidence of this lead that names the landlord")
        @NotNull @Pattern(regexp = PaperCheckRequest.ID_ALPHABET) @Size(min = 1, max = PaperCheckRequest.ID_LENGTH) String proofId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The version of the landlord's record as the caller read"
                + " it")
        @NotNull Long landlordVersion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The number of homes that pause, as it was read")
        @NotNull @Min(0) Integer affectedProperties,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Why the number is not the landlord's any more, at most"
                + " 2000 characters and without an identity number")
        @NotNull @Size(max = PaperCheckRequest.MAX_TEXT_READ) String basis,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The caller was shown that nobody, or no lead's number,"
                + " would be left for the check, and goes on")
        @NotNull Boolean deadEndConfirmed) {

    /** The evidence and the version only: the basis may name somebody. */
    @Override
    public String toString() {
        return "LandlordPhoneReleaseRequest[" + proofId + ", " + landlordVersion + "]";
    }
}
