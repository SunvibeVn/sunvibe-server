package vn.sunvibe.property.core.presentation.dto.request.landlord;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import vn.sunvibe.property.core.domain.model.intake.OwnerAnswer;

/**
 * What a manager says about the two owners of a decided case (property-create paper-owner spec 7.1). Read strictly: a field it
 * does not declare is a 400. The use case checks the text.
 */
public record CaseOwnerAnswerRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The accepted proof of the waiting intake whose owner the answer is about")
        @NotNull @Pattern(regexp = PaperCheckRequest.ID_ALPHABET) @Size(min = 1, max = PaperCheckRequest.ID_LENGTH)
        String proofId,
        @Schema(nullable = true, description = "The proof of the other side; null where the case shows none")
        @Pattern(regexp = PaperCheckRequest.ID_ALPHABET) @Size(min = 1, max = PaperCheckRequest.ID_LENGTH)
        String otherProofId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Whether the two owners are one person")
        @NotNull OwnerAnswer answer,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Why, at most 2000 characters and without an identity"
                + " number")
        @NotNull @Size(max = PaperCheckRequest.MAX_TEXT_READ) String basis,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The version of the case")
        @NotNull Long expectedVersion) {

    /** The evidence and the version only: the rest is about the landlords. */
    @Override
    public String toString() {
        return "CaseOwnerAnswerRequest[" + proofId + ", " + expectedVersion + "]";
    }
}
