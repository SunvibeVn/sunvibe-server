package vn.sunvibe.brokerage.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;

/**
 * One photo permission withdrawal as staff recorded it (brokerage-agreement US-7 AC-4, BR-9, BR-17; E05-S9a spec
 * S9a-D8): no user id, the history row of the same moment names who recorded it. Staff only; no date, channel or source
 * in a text.
 */
@Schema(name = "BrokerageAgreementPhotoConsentWithdrawal")
public record BrokerageAgreementPhotoConsentWithdrawalResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"INTERIOR", "EXTERIOR", "BOTH"},
                description = "The photo item the owner withdrew their permission for: the interior, the exterior or"
                        + " both")
        String type,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "date",
                description = "The date the owner said it; private")
        LocalDate reportedOn,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                allowableValues = {"PHONE_CALL", "IN_PERSON", "MESSAGE", "EMAIL", "OTHER"},
                description = "How it reached Sunvibe; private")
        String channel,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Where it came from, in words; private")
        String source,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "date-time",
                description = "When staff recorded it")
        Instant recordedAt) {

    @Override
    public String toString() {
        return "BrokerageAgreementPhotoConsentWithdrawalResponse[" + type + "]";
    }
}
