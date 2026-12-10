package vn.sunvibe.brokerage.core.presentation.converter;

import org.junit.jupiter.api.Test;
import vn.sunvibe.brokerage.core.application.command.AgreementActivateCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementNotSignedCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementPaperItemInput;
import vn.sunvibe.brokerage.core.application.command.AgreementPaperRecordCommand;
import vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException;
import vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException.Entry;
import vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException.Reason;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperDocumentType;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementActivationRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementNotSignedRequest;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementPaperDocumentInput;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementPaperItemInput;
import vn.sunvibe.brokerage.core.presentation.dto.request.BrokerageAgreementPaperRecordRequest;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The paper record, the not-signed record and the activation's call time to their commands (brokerage-agreement
 * E05-S11 spec 4.1 to 4.3, S11-D4 to S11-D6; PR-2 at converter level): the values as sent, the document's type one of
 * a closed list, an annex never for a first version and no agreement twice, each refused on its request path before
 * any read.
 */
class AgreementRequestConverterPaperTest {

    private static final String AGREEMENT = "01JAGRE0000000000000000001";
    private static final String AGREEMENT_2 = "01JAGRE0000000000000000002";
    private static final String STATEMENT = "brokerage-paper-record-2026-12";
    private static final LocalDate SIGNED_ON = LocalDate.parse("2026-12-08");

    private final AgreementRequestConverter converter = new AgreementRequestConverter();

    /** The document's values and the items as sent, in their order; the use case trims and checks the values. */
    @Test
    void toPaperRecordCommand_valuesAsSent() {
        AgreementPaperRecordCommand command = converter.toPaperRecordCommand(request("ANNEX",
                new BrokerageAgreementPaperItemInput(AGREEMENT_2, 2, 5L),
                new BrokerageAgreementPaperItemInput(AGREEMENT, 3, 0L)));

        assertEquals(new AgreementPaperRecordCommand(STATEMENT, PaperDocumentType.ANNEX, " PL-2026/003 ", SIGNED_ON,
                "Tran Thi B", "Nguyen Van A", "Director", List.of(new AgreementPaperItemInput(AGREEMENT_2, 2, 5L),
                        new AgreementPaperItemInput(AGREEMENT, 3, 0L))), command);
        assertEquals(PaperDocumentType.CONTRACT, converter.toPaperRecordCommand(request("CONTRACT",
                new BrokerageAgreementPaperItemInput(AGREEMENT, 1, 0L))).documentType());
    }

    /** Review Focus 1, spec 4.1: an agreement named again is refused on the repeating item, before any read. */
    @Test
    void toPaperRecordCommand_repeatedAgreement_entryOnTheRepeat() {
        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> converter.toPaperRecordCommand(request("CONTRACT",
                        new BrokerageAgreementPaperItemInput(AGREEMENT, 2, 0L),
                        new BrokerageAgreementPaperItemInput(AGREEMENT_2, 2, 0L),
                        new BrokerageAgreementPaperItemInput(AGREEMENT, 3, 1L))));

        assertEquals(Reason.VALIDATION_FAILED, refused.reason());
        assertEquals(List.of(new Entry("versions[2].agreementId", null)), refused.entries());
    }

    /** Spec 4.1, S11-D3: an annex follows an agreement, so a first version is never recorded with one. */
    @Test
    void toPaperRecordCommand_annexWithVersionOne_documentTypeEntry() {
        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> converter.toPaperRecordCommand(request("ANNEX",
                        new BrokerageAgreementPaperItemInput(AGREEMENT, 2, 0L),
                        new BrokerageAgreementPaperItemInput(AGREEMENT_2, 1, 0L))));

        assertEquals(Reason.VALIDATION_FAILED, refused.reason());
        assertEquals(List.of(new Entry("document.type", null)), refused.entries());
    }

    /** Spec 4.1: a type that is not exactly one of the two, or none, is refused with the two allowed values. */
    @Test
    void toPaperRecordCommand_unknownType_allowedValues() {
        for (String type : Arrays.asList("LEASE", "contract", "", null)) {
            AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                    () -> converter.toPaperRecordCommand(request(type,
                            new BrokerageAgreementPaperItemInput(AGREEMENT, 1, 0L))), String.valueOf(type));

            assertEquals(Reason.VALIDATION_FAILED, refused.reason());
            assertEquals(List.of(new Entry("document.type", List.of("CONTRACT", "ANNEX"))), refused.entries());
        }
    }

    /** Spec 4.2: a blank reason reads as none; any other reason as written, the use case trims and checks it. */
    @Test
    void toNotSignedCommand_blankReason_none() {
        assertEquals(new AgreementNotSignedCommand(AGREEMENT, 4L, 2, null),
                converter.toNotSignedCommand(AGREEMENT, new BrokerageAgreementNotSignedRequest(4L, 2, "   ")));
        assertEquals(new AgreementNotSignedCommand(AGREEMENT, 4L, 2, null),
                converter.toNotSignedCommand(AGREEMENT, new BrokerageAgreementNotSignedRequest(4L, 2, null)));
        assertEquals(new AgreementNotSignedCommand(AGREEMENT, 0L, 1, " The owner is abroad. "),
                converter.toNotSignedCommand(AGREEMENT, new BrokerageAgreementNotSignedRequest(0L, 1,
                        " The owner is abroad. ")));
    }

    /** Spec 4.3, S11-D6: the call time as sent, the last component; no document field beside it. */
    @Test
    void toActivateCommand_callTime_lastComponent() {
        Instant calledAt = Instant.parse("2026-12-09T03:15:30.123456789Z");

        assertEquals(new AgreementActivateCommand(AGREEMENT, 7L, 2, "brokerage-paper-activation-2026-12", null, null,
                        null, null, calledAt),
                converter.toActivateCommand(AGREEMENT, new BrokerageAgreementActivationRequest(7L, 2,
                        "brokerage-paper-activation-2026-12", null, null, null, null, calledAt)));
    }

    private static BrokerageAgreementPaperRecordRequest request(String type, BrokerageAgreementPaperItemInput... items) {
        return new BrokerageAgreementPaperRecordRequest(STATEMENT, new BrokerageAgreementPaperDocumentInput(type,
                " PL-2026/003 ", SIGNED_ON, "Tran Thi B", "Nguyen Van A", "Director"), List.of(items));
    }
}
