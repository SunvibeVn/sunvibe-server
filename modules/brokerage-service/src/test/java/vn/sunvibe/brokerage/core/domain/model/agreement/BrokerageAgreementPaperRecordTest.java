package vn.sunvibe.brokerage.core.domain.model.agreement;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The paper record in the aggregate (brokerage-agreement US-2 AC-1, AC-3, BR-5, BR-10, BR-11; E05-S11 spec S11-D3,
 * S11-D8): a signed record keeps the agreement awaiting confirmation, a not-signed one makes it drafting again, each only
 * on a version locked for signing within its 7 days, and the 14 days of activation run from the record. The boundaries
 * are proved with a fixed {@code now}.
 */
class BrokerageAgreementPaperRecordTest {

    private static final Instant NOW = Instant.parse("2026-12-10T03:00:00.123456Z");
    private static final Instant CREATED = NOW.minus(Duration.ofDays(5));
    private static final Instant SENT = NOW.minus(Duration.ofDays(2));
    private static final AgreementPeriod PERIOD =
            new AgreementPeriod(LocalDate.parse("2027-01-01"), LocalDate.parse("2027-12-31"));
    private static final PhotoConsent CONSENT = new PhotoConsent(true, false);
    private static final VersionTerms TERMS = new VersionTerms(8_000_000L,
            new TermsDeposit(DepositBasis.MONTHS, 2, null), 12, 1, List.of());
    private static final BrokerageFee FEE = new BrokerageFee(FeeFormula.of(FeeFormulaType.FIXED_AMOUNT, null,
            2_000_000L, null), 7, FeeFormula.of(FeeFormulaType.NOT_CHARGED, null, null, null),
            new EarlyLeaseEndRefund(EarlyLeaseEndType.NO_REFUND, null, null), 90);
    private static final PaperDocument PAPER = new PaperDocument(PaperDocumentType.CONTRACT, "HDMG-1",
            LocalDate.parse("2026-12-09"), "Nguyen Van A", "Tran B", "Giam doc");
    private static final PaperRecord SIGNED = PaperRecord.signed("S1", NOW, RecordingStatement.VERSION, PAPER);
    private static final PaperRecord NOT_SIGNED = PaperRecord.notSigned("S1", NOW, null);

    @Test
    void recordSignedPaper_answerable_awaitingConfirmationWithRecord() {
        BrokerageAgreement recorded = awaitingOwner().recordSignedPaper(1, SIGNED, NOW);

        assertEquals(AgreementStatus.AWAITING_CONFIRMATION, recorded.getStatus());
        assertEquals(NOW, recorded.getUpdatedAt());
        AgreementVersion version = recorded.getVersions().getFirst();
        assertEquals(VersionStatus.OWNER_CONFIRMED, version.getStatus());
        assertSame(SIGNED, version.getPaperRecordOrNull());
        assertNull(version.getOwnerAnswerOrNull());
        assertEquals(NOW.plus(Duration.ofDays(14)), version.activateByOrNull());
    }

    @Test
    void recordNotSigned_answerable_draftingAgain() {
        BrokerageAgreement recorded = awaitingOwner().recordNotSigned(1, NOT_SIGNED, NOW);

        assertEquals(AgreementStatus.DRAFTING, recorded.getStatus());
        AgreementVersion version = recorded.getVersions().getFirst();
        assertEquals(VersionStatus.OWNER_REJECTED, version.getStatus());
        assertSame(NOT_SIGNED, version.getPaperRecordOrNull());
        assertNull(version.activateByOrNull());
    }

    @Test
    void recordSignedPaper_notAnswerable_illegalState() {
        Instant deadline = SENT.plus(Duration.ofDays(7));
        assertThrows(IllegalStateException.class, () -> awaitingOwner().recordSignedPaper(1, SIGNED, deadline));
        assertThrows(IllegalStateException.class, () -> awaitingOwner().recordNotSigned(1, NOT_SIGNED, deadline));
        assertThrows(IllegalStateException.class, () -> awaitingOwner().recordSignedPaper(2, SIGNED, NOW));

        BrokerageAgreement recorded = awaitingOwner().recordSignedPaper(1, SIGNED, NOW);
        assertThrows(IllegalStateException.class, () -> recorded.recordSignedPaper(1, SIGNED, NOW));
        assertThrows(IllegalStateException.class, () -> recorded.recordNotSigned(1, NOT_SIGNED, NOW));

        assertThrows(IllegalArgumentException.class, () -> awaitingOwner().recordSignedPaper(1, NOT_SIGNED, NOW));
        assertThrows(IllegalArgumentException.class, () -> awaitingOwner().recordNotSigned(1, SIGNED, NOW));
    }

    @Test
    void dueLapse_signedRecordPastFourteenDays_lapsedAtRecordPlusFourteenDays() {
        BrokerageAgreement recorded = awaitingOwner().recordSignedPaper(1, SIGNED, NOW);
        Instant deadline = NOW.plus(Duration.ofDays(14));

        assertNull(recorded.dueLapseOrNull(deadline.minus(1, ChronoUnit.MICROS)));
        assertSame(recorded, recorded.withDueLapse(deadline.minus(1, ChronoUnit.MICROS)));
        AgreementVersion due = recorded.dueLapseOrNull(deadline);
        assertEquals(1, due.getVersionNo());
        assertEquals(deadline, due.lapseDeadlineOrNull());

        BrokerageAgreement lapsed = recorded.withDueLapse(deadline);
        assertEquals(AgreementStatus.DRAFTING, lapsed.getStatus());
        AgreementVersion version = lapsed.getVersions().getFirst();
        assertEquals(VersionStatus.LAPSED, version.getStatus());
        assertSame(SIGNED, version.getPaperRecordOrNull());
        assertEquals(deadline, version.activateByOrNull());
    }

    private static BrokerageAgreement awaitingOwner() {
        return BrokerageAgreement.load("A1", "U1", "P101", "P1", TransactionType.LONG_TERM_RENT, "O1", "L1",
                AgreementStatus.AWAITING_CONFIRMATION, "S1", CREATED, SENT, 7L, List.of(AgreementVersion.load("V1", 1,
                        VersionStatus.AWAITING_OWNER, PERIOD, "L1", "I1", "S1", CREATED, SENT, CONSENT, TERMS, FEE,
                        SENT)));
    }
}
