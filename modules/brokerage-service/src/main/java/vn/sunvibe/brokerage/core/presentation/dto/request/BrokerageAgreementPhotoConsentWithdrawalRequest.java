package vn.sunvibe.brokerage.core.presentation.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * Staff record that the owner withdrew or narrowed the photo permission outside the site (brokerage-agreement US-7 AC-1,
 * BR-9, BR-16; E05-S9b spec 4.1, S9b-D16). The recorder is the signed-in caller and the time the server's, so neither is
 * a field. No data version: the owner's word is recorded on the state read under the locks.
 */
@Schema(name = "BrokerageAgreementPhotoConsentWithdrawalRequest", example = "{\"type\":\"INTERIOR\","
        + "\"reportedOn\":\"2026-12-20\",\"channel\":\"PHONE_CALL\",\"source\":\"The owner called the office line.\"}")
public record BrokerageAgreementPhotoConsentWithdrawalRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"INTERIOR", "EXTERIOR", "BOTH"},
                description = "What the owner no longer allows. INTERIOR: photos of the interior and common areas;"
                        + " EXTERIOR: photos of the exterior; BOTH: neither")
        String type,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The date the owner said it, a calendar date"
                + " in Vietnam from 2000-01-01 to today")
        LocalDate reportedOn,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                allowableValues = {"PHONE_CALL", "IN_PERSON", "MESSAGE", "EMAIL", "OTHER"},
                description = "How the owner said it")
        String channel,
        @Size(max = 500)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Private: who passed on the owner's word"
                + " and how; recorded as staff entered it, without a check; at most 500 characters as sent, trimmed, not"
                + " blank; no control or bidirectional formatting character")
        String source) {

    /**
     * brokerage-agreement BR-17: the date, the channel and the source stay out of every log. So does the type: any text
     * until the converter refuses an unknown one (SV-366).
     */
    @Override
    public String toString() {
        return "BrokerageAgreementPhotoConsentWithdrawalRequest[hidden]";
    }
}
