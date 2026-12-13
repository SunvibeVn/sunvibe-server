package vn.sunvibe.brokerage.core.domain.model.agreement;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The signing date of a version (brokerage-agreement BR-9 "Phạm vi áp"; E05-S9a spec S9a-D5, WD-4): the signed paper
 * record's document first, else the old path's activation document, else none.
 */
class AgreementVersionSignedOnTest {

    private static final Instant CREATED = Instant.parse("2026-12-01T03:15:00.123456Z");
    private static final Instant SENT = Instant.parse("2026-12-03T08:30:00.654321Z");
    private static final Instant RECORDED_AT = SENT.plus(Duration.ofHours(5));
    private static final AgreementPeriod PERIOD =
            new AgreementPeriod(LocalDate.parse("2027-01-01"), LocalDate.parse("2027-12-31"));
    private static final PhotoConsent CONSENT = new PhotoConsent(true, true);
    private static final VersionTerms TERMS = new VersionTerms(8_000_000L,
            new TermsDeposit(DepositBasis.MONTHS, 2, null), 12, 1, List.of());
    private static final BrokerageFee FEE = new BrokerageFee(FeeFormula.of(FeeFormulaType.FIXED_AMOUNT, null,
            2_000_000L, null), 7, FeeFormula.of(FeeFormulaType.NOT_CHARGED, null, null, null),
            new EarlyLeaseEndRefund(EarlyLeaseEndType.NO_REFUND, null, null), 90);
    private static final LocalDate PAPER_SIGNED_ON = LocalDate.parse("2026-12-03");
    private static final LocalDate DOCUMENT_SIGNED_ON = LocalDate.parse("2026-12-02");
    private static final PaperDocument PAPER = new PaperDocument(PaperDocumentType.CONTRACT, "HDMG-1",
            PAPER_SIGNED_ON, "Nguyen Van A", "Tran B", "Giam doc");
    private static final PaperRecord SIGNED = PaperRecord.signed("S1", RECORDED_AT, RecordingStatement.VERSION, PAPER);
    private static final PaperRecord NOT_SIGNED = PaperRecord.notSigned("S1", RECORDED_AT, null);
    private static final OwnerAnswer CONFIRMED = OwnerAnswer.confirmed("O1", AgreementStatement.VERSION, RECORDED_AT);
    private static final SignedDocument DOCUMENT = new SignedDocument("HDMG-2", DOCUMENT_SIGNED_ON, "A", "B");
    private static final ActivationDecision ON_PAPER = ActivationDecision.activatedOnPaper("M1",
            RECORDED_AT.plus(Duration.ofHours(3)), PaperActivationStatement.VERSION, RECORDED_AT.plus(Duration.ofHours(2)));
    private static final ActivationDecision ON_DOCUMENT = ActivationDecision.activated("M1",
            RECORDED_AT.plus(Duration.ofHours(3)), ActivationStatement.VERSION, DOCUMENT);
    private static final ActivationDecision REFUSAL = ActivationDecision.refused("M1",
            RECORDED_AT.plus(Duration.ofHours(3)), ActivationRefusalType.RECORD_WRONG, null);

    @Test
    void signedOnOrNull_paperRecordThenActivationThenNull() {
        assertEquals(PAPER_SIGNED_ON, version(VersionStatus.OWNER_CONFIRMED, null, null, SIGNED).signedOnOrNull());
        assertEquals(PAPER_SIGNED_ON, version(VersionStatus.EFFECTIVE, null, ON_PAPER, SIGNED).signedOnOrNull());

        assertEquals(DOCUMENT_SIGNED_ON, version(VersionStatus.EFFECTIVE, CONFIRMED, ON_DOCUMENT, null)
                .signedOnOrNull());
        assertEquals(DOCUMENT_SIGNED_ON, version(VersionStatus.ACTIVATED, CONFIRMED, ON_DOCUMENT, null)
                .signedOnOrNull());

        assertNull(version(VersionStatus.AWAITING_OWNER, null, null, null).signedOnOrNull());
        assertNull(version(VersionStatus.OWNER_CONFIRMED, CONFIRMED, null, null).signedOnOrNull());
        assertNull(version(VersionStatus.OWNER_REJECTED, null, null, NOT_SIGNED).signedOnOrNull());
        assertNull(version(VersionStatus.ACTIVATION_REFUSED, CONFIRMED, REFUSAL, null).signedOnOrNull());
        assertNull(AgreementVersion.load("V1", 1, VersionStatus.DRAFT, PERIOD, "L1", "I1", "S1", CREATED, CREATED)
                .signedOnOrNull());
    }

    private static AgreementVersion version(VersionStatus status, OwnerAnswer answerOrNull,
                                            ActivationDecision decisionOrNull, PaperRecord recordOrNull) {
        return AgreementVersion.load("V1", 1, status, PERIOD, "L1", "I1", "S1", CREATED, SENT, CONSENT, TERMS, FEE,
                SENT, answerOrNull, decisionOrNull, recordOrNull);
    }
}
