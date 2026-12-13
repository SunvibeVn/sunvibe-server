package vn.sunvibe.brokerage.core.presentation.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * Staff record that the owner withdrew their public photo permission for one item or both (brokerage-agreement US-7
 * AC-1, BR-9, BR-16; E05-S9a spec 4.1, S9a-D6). The checks run by stage: reading the body, the bound of the source, the
 * converter (the type, a missing date, the channel), then the domain (the date's bounds, the source's rules). No data
 * version: like a stop, a withdrawal is recorded on the state read under its locks.
 */
@Schema(name = "BrokerageAgreementPhotoConsentWithdrawalRequest", example = "{\"type\":\"INTERIOR\","
        + "\"reportedOn\":\"2026-12-02\",\"channel\":\"PHONE_CALL\",\"source\":\"The owner called the assigned Sale.\"}")
public record BrokerageAgreementPhotoConsentWithdrawalRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"INTERIOR", "EXTERIOR", "BOTH"},
                description = "INTERIOR: photos of the interior and common areas; EXTERIOR: photos of the exterior;"
                        + " BOTH: both items")
        String type,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The date the owner said it, a calendar date"
                + " in Vietnam from 2000-01-01 to today")
        LocalDate reportedOn,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                allowableValues = {"PHONE_CALL", "IN_PERSON", "MESSAGE", "EMAIL", "OTHER"},
                description = "How the owner said it")
        String channel,
        @Size(max = 500)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Private; who said it and how it reached"
                + " Sunvibe, in words; at most 500 characters as sent, not blank once trimmed; no control or"
                + " bidirectional formatting character")
        String source) {

    /** brokerage-agreement BR-17: the date, the channel and the source stay out of every log. */
    @Override
    public String toString() {
        return "BrokerageAgreementPhotoConsentWithdrawalRequest[" + type + "]";
    }
}
