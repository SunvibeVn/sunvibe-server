package vn.sunvibe.property.core.presentation.dto.request.landlord;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * An acceptance that named the wrong person (property-create paper-owner spec 7.1). Read strictly: a field it does not declare
 * is a 400. The use case checks the text.
 */
public record PaperCheckCancellationRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The accepted evidence the checker read")
        @NotNull @Pattern(regexp = PaperCheckRequest.ID_ALPHABET) @Size(min = 1, max = PaperCheckRequest.ID_LENGTH) String proofId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The version of the landlord's record in that answer")
        @NotNull Long landlordVersion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Why it was wrong, at most 2000 characters and without"
                + " an identity number")
        @NotNull @Size(max = PaperCheckRequest.MAX_TEXT_READ) String basis,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The version of the intake in that answer")
        @NotNull Long expectedVersion) {

    /** The evidence and the versions only: the rest is about the landlord. */
    @Override
    public String toString() {
        return "PaperCheckCancellationRequest[" + proofId + ", " + landlordVersion + ", " + expectedVersion + "]";
    }
}
