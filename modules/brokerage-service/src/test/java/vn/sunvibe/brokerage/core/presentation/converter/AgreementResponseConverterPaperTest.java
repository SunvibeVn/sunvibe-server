package vn.sunvibe.brokerage.core.presentation.converter;

import org.junit.jupiter.api.Test;
import vn.sunvibe.brokerage.core.application.query.AgreementDetailView;
import vn.sunvibe.brokerage.core.application.query.AgreementDetailView.PaperRecordStatementView;
import vn.sunvibe.brokerage.core.application.query.AgreementDetailView.VersionView;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingRightView;
import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationDecision;
import vn.sunvibe.brokerage.core.domain.model.agreement.AdvertisingScope;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.BrokerageFee;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperDocument;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperDocumentType;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperRecord;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsent;
import vn.sunvibe.brokerage.core.domain.model.agreement.TransactionType;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionTerms;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementDetailResponse;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementPaperRecordResponse;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementStatementResponse;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementVersionActivationResponse;
import vn.sunvibe.brokerage.core.presentation.dto.response.BrokerageAgreementVersionResponse;

import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The paper parts of the detail as codes and plain values (brokerage-agreement E05-S11 spec S11-D12, 4.6): each version's
 * record without the recorder's id, the activation's call time on the paper path, and the recording statement.
 */
class AgreementResponseConverterPaperTest {

    private static final String AGREEMENT = "01JAGREEMENT00000000000001";
    private static final String RECORDER = "01JUSER0000000000000000001";
    private static final Instant CREATED = Instant.parse("2026-12-01T03:15:00Z");
    private static final Instant RECORDED = Instant.parse("2026-12-04T02:30:00.123456Z");
    private static final LocalDate SIGNED_ON = LocalDate.parse("2026-12-03");

    private final AgreementResponseConverter converter = new AgreementResponseConverter();

    /** The record's nine values, the recorder's id in none of them (BR-17). */
    @Test
    void paperRecord_signed_noUserIdAllValues() {
        PaperRecord record = PaperRecord.signed(RECORDER, RECORDED, "brokerage-paper-record-2026-12",
                new PaperDocument(PaperDocumentType.CONTRACT, "HDMG-2026/014", SIGNED_ON, "Tran Thi B", "Nguyen Van A",
                        "Director"));

        BrokerageAgreementVersionResponse version = only(converter.toDetail(view(record, null, null)));

        assertEquals(new BrokerageAgreementPaperRecordResponse("SIGNED", RECORDED, "CONTRACT", "HDMG-2026/014", SIGNED_ON,
                "Tran Thi B", "Nguyen Van A", "Director", null), version.paperRecord());
        assertEquals(List.of("outcome", "recordedAt", "documentType", "documentNumber", "signedOn", "ownerSignatoryName",
                        "sunvibeSignatoryName", "sunvibeSignatoryTitle", "notSignedReason"),
                Arrays.stream(BrokerageAgreementPaperRecordResponse.class.getRecordComponents())
                        .map(RecordComponent::getName).toList());
        assertNull(version.activation());
    }

    @Test
    void paperRecord_notSigned_reasonOnly() {
        BrokerageAgreementVersionResponse version = only(converter.toDetail(view(
                PaperRecord.notSigned(RECORDER, RECORDED, "The owner is abroad."), null, null)));

        assertEquals(new BrokerageAgreementPaperRecordResponse("NOT_SIGNED", RECORDED, null, null, null, null, null, null,
                "The owner is abroad."), version.paperRecord());
        assertNull(only(converter.toDetail(view(null, null, null))).paperRecord());
    }

    /** Spec S11-D12: an activation on the paper answers the call time and no document value. */
    @Test
    void version_activationOnPaper_ownerCalledAtNoDocument() {
        Instant decided = RECORDED.plusSeconds(3600);
        Instant calledAt = RECORDED.plusSeconds(600);
        ActivationDecision decision = ActivationDecision.activatedOnPaper("01JUSER0000000000000000002", decided,
                "brokerage-paper-activation-2026-12", calledAt);

        BrokerageAgreementVersionResponse version = only(converter.toDetail(view(null, decision, null)));

        assertEquals(new BrokerageAgreementVersionActivationResponse("ACTIVATED", decided, null, null, null, null, null,
                null, calledAt), version.activation());
    }

    /** Spec S11-D12: the recording statement's version and text while the latest version waits for its record. */
    @Test
    void toDetail_paperRecordStatement_versionAndText() {
        BrokerageAgreementDetailResponse detail = converter.toDetail(view(null, null,
                new PaperRecordStatementView("brokerage-paper-record-2026-12", "I have the agreement signed.")));

        assertEquals(new BrokerageAgreementStatementResponse("brokerage-paper-record-2026-12",
                "I have the agreement signed."), detail.paperRecordStatement());
        assertNull(converter.toDetail(view(null, null, null)).paperRecordStatement());
    }

    private static BrokerageAgreementVersionResponse only(BrokerageAgreementDetailResponse detail) {
        assertEquals(1, detail.versions().size());
        return detail.versions().get(0);
    }

    private static AgreementDetailView view(PaperRecord recordOrNull, ActivationDecision decisionOrNull,
                                            PaperRecordStatementView statementOrNull) {
        VersionView version = new VersionView(1, VersionStatus.OWNER_CONFIRMED, LocalDate.parse("2026-12-10"),
                LocalDate.parse("2027-12-09"), CREATED, AdvertisingScope.SUNVIBE_CHANNELS, PhotoConsent.NONE,
                VersionTerms.NONE, BrokerageFee.NONE, CREATED, CREATED.plusSeconds(7 * 86_400L), null, null, null,
                decisionOrNull, recordOrNull);
        return new AgreementDetailView(AGREEMENT, AgreementStatus.AWAITING_CONFIRMATION, TransactionType.LONG_TERM_RENT,
                "U1", "P101", "L1", CREATED, List.of(version), 3L, false, new AdvertisingRightView("U1", AGREEMENT, false,
                false, List.of("NOT_IN_EFFECT"), null, null, false, false, null, null, null, null), false, null, null,
                null, List.of(), false, List.of(), statementOrNull, List.of(), false, false);
    }
}
