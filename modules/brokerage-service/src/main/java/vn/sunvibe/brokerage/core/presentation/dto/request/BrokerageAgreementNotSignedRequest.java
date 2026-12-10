package vn.sunvibe.brokerage.core.presentation.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The basis lead's assigned Sale records that the owner did not sign the version locked for signing
 * (brokerage-agreement US-2 AC-3, BR-10; E05-S11 spec 4.2, S11-D5). Unknown properties are ignored: the recorder is the
 * signed-in one, never a body field.
 */
@Schema(name = "BrokerageAgreementNotSignedRequest")
public record BrokerageAgreementNotSignedRequest(
        @NotNull @Min(0)
        @Schema(format = "int64", minimum = "0", description = "The dataVersion of the detail the caller read")
        Long expectedDataVersion,
        @NotNull @Min(1) @Max(10000)
        @Schema(description = "The number of the version locked for signing")
        Integer versionNo,
        @Size(max = 500)
        @Schema(nullable = true, description = "Optional and private; trimmed, and stored only when not blank; no control"
                + " or bidirectional formatting character", example = "The owner wants a higher rent.")
        String reason) {

    /** brokerage-agreement BR-17: the reason stays out of every log line. */
    @Override
    public String toString() {
        return "BrokerageAgreementNotSignedRequest[" + versionNo + ", dataVersion=" + expectedDataVersion + "]";
    }
}
