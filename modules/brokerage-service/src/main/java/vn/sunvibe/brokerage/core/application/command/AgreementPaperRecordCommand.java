package vn.sunvibe.brokerage.core.application.command;

import vn.sunvibe.brokerage.core.domain.model.agreement.PaperDocumentType;

import java.time.LocalDate;
import java.util.List;

/**
 * The basis lead's assigned Sale records one signed paper document for 1 to 20 versions of one owner
 * (brokerage-agreement US-2 AC-1, AC-4, BR-10; E05-S11 spec S11-D4): the document's values as entered and the items in
 * the order given, no agreement twice (the converter checks it).
 *
 * @param statementVersion the recording statement the Sale read
 */
public record AgreementPaperRecordCommand(String statementVersion, PaperDocumentType documentType,
                                          String documentNumber, LocalDate signedOn, String ownerSignatoryName,
                                          String sunvibeSignatoryName, String sunvibeSignatoryTitle,
                                          List<AgreementPaperItemInput> items) {

    public AgreementPaperRecordCommand {
        items = List.copyOf(items);
    }

    /** brokerage-agreement BR-17: no value of the document in any log line. */
    @Override
    public String toString() {
        return "AgreementPaperRecordCommand[" + documentType + ", " + items.size() + " versions]";
    }
}
