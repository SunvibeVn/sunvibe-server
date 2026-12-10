package vn.sunvibe.brokerage.core.presentation.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * The basis lead's assigned Sale records the signed paper document for one or several versions of one owner locked for
 * signing (brokerage-agreement US-2 AC-1, AC-4, BR-10; E05-S11 spec 4.1, S11-D4). Unknown properties are ignored: the
 * recorder is the signed-in one, never a body field; no copy of the document is sent.
 */
@Schema(name = "BrokerageAgreementPaperRecordRequest")
public record BrokerageAgreementPaperRecordRequest(
        @NotNull @Size(min = 1, max = 40)
        @Schema(description = "The recording statement version the Sale made", example = "brokerage-paper-record-2026-12")
        String statementVersion,
        @NotNull @Valid
        @Schema(description = "The signed document as written on it")
        BrokerageAgreementPaperDocumentInput document,
        @NotNull @Size(min = 1, max = 20) @Valid
        @Schema(description = "1 to 20 versions of one owner the document covers, no agreement twice; all recorded or"
                + " none")
        List<@NotNull BrokerageAgreementPaperItemInput> versions) {

    /** brokerage-agreement BR-17: no value of the document in any log line. */
    @Override
    public String toString() {
        return "BrokerageAgreementPaperRecordRequest[" + (versions == null ? 0 : versions.size()) + " versions]";
    }
}
