package vn.sunvibe.brokerage.core.presentation.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * One version a signed paper document covers (brokerage-agreement US-2 AC-4; E05-S11 spec 4.1): its agreement, its number
 * and the data version the caller read.
 */
@Schema(name = "BrokerageAgreementPaperItemInput")
public record BrokerageAgreementPaperItemInput(
        @NotNull @Size(min = 1, max = 26)
        @Schema(description = "The agreement's id; no agreement twice in one request", example = "01JAGREEMENT00000000000000")
        String agreementId,
        @NotNull @Min(1) @Max(10000)
        @Schema(description = "The number of the version locked for signing the caller compared")
        Integer versionNo,
        @NotNull @Min(0)
        @Schema(format = "int64", minimum = "0", description = "The agreement's dataVersion the caller read")
        Long expectedDataVersion) {
}
