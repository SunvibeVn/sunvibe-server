package vn.sunvibe.brokerage.core.presentation.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * The signed paper document as written on it (brokerage-agreement US-2 AC-1, BR-10; E05-S11 spec 4.1, S11-D3). Private
 * (brokerage-agreement BR-17): no value of it in any log line. Sunvibe keeps no copy of the document itself. The type
 * carries no bean constraint: the converter refuses a missing or unknown one with the two allowed values.
 */
@Schema(name = "BrokerageAgreementPaperDocumentInput")
public record BrokerageAgreementPaperDocumentInput(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"CONTRACT", "ANNEX"},
                description = "CONTRACT: the brokerage agreement itself; ANNEX: an annex for a later version, never for"
                        + " version 1")
        String type,
        @NotNull @Size(min = 1, max = 50)
        @Schema(description = "The document's number as written on it; private; 1 to 50 characters after trimming, no"
                + " control or bidirectional formatting character", example = "HDMG-2026/014")
        String number,
        @NotNull
        @Schema(description = "The date the document was signed, a calendar date in Vietnam from 2000-01-01 to today",
                example = "2026-12-08")
        LocalDate signedOn,
        @NotNull @Size(min = 1, max = 100)
        @Schema(description = "The owner's signatory's name as written on the document; private; 1 to 100 characters"
                + " after trimming, no control or bidirectional formatting character", example = "Tran Thi B")
        String ownerSignatoryName,
        @NotNull @Size(min = 1, max = 100)
        @Schema(description = "Sunvibe's signatory's name as written on the document; private; 1 to 100 characters after"
                + " trimming, no control or bidirectional formatting character", example = "Nguyen Van A")
        String sunvibeSignatoryName,
        @NotNull @Size(min = 1, max = 100)
        @Schema(description = "Sunvibe's signatory's title as written on the document; private; 1 to 100 characters"
                + " after trimming, no control or bidirectional formatting character", example = "Director")
        String sunvibeSignatoryTitle) {

    /**
     * brokerage-agreement BR-17: the document's values stay out of every log line.
     * So does the type: any text until the converter refuses an unknown one (SV-366).
     */
    @Override
    public String toString() {
        return "BrokerageAgreementPaperDocumentInput[hidden]";
    }
}
