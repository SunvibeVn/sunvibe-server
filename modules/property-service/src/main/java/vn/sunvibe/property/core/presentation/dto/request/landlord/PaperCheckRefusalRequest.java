package vn.sunvibe.property.core.presentation.dto.request.landlord;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import vn.sunvibe.property.core.domain.model.intake.PaperRefusalReason;

/**
 * Why a checker does not accept the evidence (property-create paper-owner spec 7.1). Read strictly: a field it does not declare
 * is a 400. The use case checks the text, and whether this person may still give this reason.
 */
public record PaperCheckRefusalRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The evidence the checker read")
        @NotNull @Pattern(regexp = PaperCheckRequest.ID_ALPHABET) @Size(min = 1, max = PaperCheckRequest.ID_LENGTH) String proofId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull PaperRefusalReason reason,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Who sent the lead, when the landlord was asked")
        @NotNull Sender leadSentBy,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "What was found, for the next checker, at most 2000"
                + " characters and without an identity number")
        @NotNull @Size(max = PaperCheckRequest.MAX_TEXT_READ) String basis,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The version of the intake in that answer")
        @NotNull Long expectedVersion) {

    /** The values of {@code LeadSender}, and one more: a paper may be refused before anybody is called. */
    @Schema(name = "PaperCheckRefusalSender")
    public enum Sender {
        LANDLORD,
        OTHER_NOT_STAFF,
        STAFF,
        NOT_ASKED
    }

    /** The evidence and the version only: the rest is about the landlord. */
    @Override
    public String toString() {
        return "PaperCheckRefusalRequest[" + proofId + ", " + expectedVersion + "]";
    }
}
