package vn.sunvibe.brokerage.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;

/**
 * One recorded withdrawal of the photo permission (brokerage-agreement US-7 AC-4, BR-9, BR-17; E05-S9b spec S9b-D8): no
 * user id. Staff only; no date, channel or source in a text.
 */
@Schema(name = "BrokerageAgreementPhotoConsentWithdrawal")
public record BrokerageAgreementPhotoConsentWithdrawalResponse(
        @Schema(allowableValues = {"INTERIOR", "EXTERIOR", "BOTH"}, description = "What the owner no longer allows."
                + " INTERIOR: photos of the interior and common areas; EXTERIOR: photos of the exterior; BOTH: neither")
        String type,
        @Schema(description = "The date the owner said it, a calendar date in Vietnam")
        LocalDate reportedOn,
        @Schema(allowableValues = {"PHONE_CALL", "IN_PERSON", "MESSAGE", "EMAIL", "OTHER"},
                description = "How the owner said it")
        String channel,
        @Schema(description = "Private: who passed on the owner's word and how; recorded as staff entered it, without"
                + " a check")
        String source,
        @Schema(description = "When staff recorded it")
        Instant recordedAt) {

    @Override
    public String toString() {
        return "BrokerageAgreementPhotoConsentWithdrawalResponse[" + type + "]";
    }
}
