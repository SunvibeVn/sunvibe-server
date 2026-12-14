package vn.sunvibe.brokerage.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;

/**
 * What staff recorded for a version locked for signing (brokerage-agreement US-2 AC-1, AC-3, BR-10; E05-S11 spec
 * S11-D12): the signed document as written on it, or that the owner did not sign with staff's reason. No user id: the
 * history names who recorded it. Staff data, private (brokerage-agreement BR-17): the landlord's read never fills it.
 */
@Schema(name = "BrokerageAgreementPaperRecord")
public record BrokerageAgreementPaperRecordResponse(
        @Schema(allowableValues = {"SIGNED", "NOT_SIGNED"}, description = "SIGNED: the owner signed the document below;"
                + " NOT_SIGNED: the owner did not sign the version")
        String outcome,
        @Schema(description = "When staff recorded it")
        Instant recordedAt,
        @Schema(nullable = true, allowableValues = {"CONTRACT", "ANNEX"}, description = "The signed document's kind; set"
                + " for SIGNED")
        String documentType,
        @Schema(nullable = true, description = "The signed document's number as written on it; set for SIGNED")
        String documentNumber,
        @Schema(nullable = true, description = "The signing date, a calendar date in Vietnam time; set for SIGNED")
        LocalDate signedOn,
        @Schema(nullable = true, description = "The owner's signatory's name as written; set for SIGNED")
        String ownerSignatoryName,
        @Schema(nullable = true, description = "Sunvibe's signatory's name as written; set for SIGNED")
        String sunvibeSignatoryName,
        @Schema(nullable = true, description = "Sunvibe's signatory's title as written; set for SIGNED")
        String sunvibeSignatoryTitle,
        @Schema(nullable = true, description = "Staff's private reason; set for NOT_SIGNED when one was given")
        String notSignedReason) {

    /** brokerage-agreement BR-17: the document's values and the reason stay out of every log line. */
    @Override
    public String toString() {
        return "BrokerageAgreementPaperRecordResponse[" + outcome + "]";
    }
}
