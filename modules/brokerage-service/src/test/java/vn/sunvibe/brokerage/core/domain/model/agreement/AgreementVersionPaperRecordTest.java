package vn.sunvibe.brokerage.core.domain.model.agreement;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The paper record of a version (brokerage-agreement US-2 AC-1, AC-3, US-3, BR-10, BR-11; E05-S11 spec S11-D3, S11-D6,
 * S11-D8): the transition that records it, its invariants one way only, which copies keep it, the 14 days of activation
 * from the record, and the activation decision of either basis. Boundaries with a fixed {@code now}.
 */
class AgreementVersionPaperRecordTest {

    private static final Instant CREATED = Instant.parse("2026-12-01T03:15:00.123456Z");
    private static final Instant SENT = Instant.parse("2026-12-03T08:30:00.654321Z");
    private static final Instant RECORDED_AT = SENT.plus(Duration.ofHours(5));
    private static final Instant ACTIVATE_BY = RECORDED_AT.plus(Duration.ofDays(14));
    private static final AgreementPeriod PERIOD =
            new AgreementPeriod(LocalDate.parse("2027-01-01"), LocalDate.parse("2027-12-31"));
    private static final PhotoConsent CONSENT = new PhotoConsent(true, false);
    private static final VersionTerms TERMS = new VersionTerms(8_000_000L,
            new TermsDeposit(DepositBasis.MONTHS, 2, null), 12, 1, List.of());
    private static final BrokerageFee FEE = new BrokerageFee(FeeFormula.of(FeeFormulaType.FIXED_AMOUNT, null,
            2_000_000L, null), 7, FeeFormula.of(FeeFormulaType.NOT_CHARGED, null, null, null),
            new EarlyLeaseEndRefund(EarlyLeaseEndType.NO_REFUND, null, null), 90);
    private static final PaperDocument PAPER = new PaperDocument(PaperDocumentType.CONTRACT, "HDMG-1",
            LocalDate.parse("2026-12-03"), "Nguyen Van A", "Tran B", "Giam doc");
    private static final PaperRecord SIGNED = PaperRecord.signed("S1", RECORDED_AT, RecordingStatement.VERSION, PAPER);
    private static final PaperRecord NOT_SIGNED = PaperRecord.notSigned("S1", RECORDED_AT, "Owner wants more.");
    private static final OwnerAnswer CONFIRMED = OwnerAnswer.confirmed("O1", AgreementStatement.VERSION, RECORDED_AT);
    private static final SignedDocument DOCUMENT = new SignedDocument("HDMG-1", LocalDate.parse("2026-12-03"), "A", "B");
    private static final Instant CALLED_AT = RECORDED_AT.plus(Duration.ofHours(2));
    private static final ActivationDecision ON_PAPER = ActivationDecision.activatedOnPaper("M1",
            RECORDED_AT.plus(Duration.ofHours(3)), PaperActivationStatement.VERSION, CALLED_AT);
    private static final ActivationDecision ON_DOCUMENT = ActivationDecision.activated("M1",
            RECORDED_AT.plus(Duration.ofHours(3)), ActivationStatement.VERSION, DOCUMENT);
    private static final ActivationDecision REFUSAL = ActivationDecision.refused("M1",
            RECORDED_AT.plus(Duration.ofHours(3)), ActivationRefusalType.RECORD_WRONG, null);

    @Test
    void paperRecorded_signed_ownerConfirmedActivateByFourteenDays() {
        AgreementVersion recorded = awaiting().paperRecorded(SIGNED, RECORDED_AT);

        assertEquals(VersionStatus.OWNER_CONFIRMED, recorded.getStatus());
        assertNull(recorded.getOwnerAnswerOrNull());
        assertNull(recorded.getActivationOrNull());
        assertSame(SIGNED, recorded.getPaperRecordOrNull());
        assertEquals(SENT, recorded.getSentAtOrNull());
        assertEquals(RECORDED_AT, recorded.getUpdatedAt());
        assertEquals(ACTIVATE_BY, recorded.activateByOrNull());
        assertEquals(ACTIVATE_BY, recorded.lapseDeadlineOrNull());
        assertTrue(recorded.activatableAt(ACTIVATE_BY.minus(1, ChronoUnit.MICROS)));
        assertFalse(recorded.activatableAt(ACTIVATE_BY));
        assertFalse(recorded.activationLapseDueAt(ACTIVATE_BY.minus(1, ChronoUnit.MICROS)));
        assertTrue(recorded.activationLapseDueAt(ACTIVATE_BY));
    }

    @Test
    void paperRecorded_notSigned_ownerRejected() {
        AgreementVersion recorded = awaiting().paperRecorded(NOT_SIGNED, RECORDED_AT);

        assertEquals(VersionStatus.OWNER_REJECTED, recorded.getStatus());
        assertNull(recorded.getOwnerAnswerOrNull());
        assertSame(NOT_SIGNED, recorded.getPaperRecordOrNull());
        assertNull(recorded.activateByOrNull());
        assertNull(recorded.lapseDeadlineOrNull());
        assertFalse(recorded.activatableAt(RECORDED_AT));
    }

    @Test
    void load_recordBesideOwnerAnswerOrOnDraft_illegalState() {
        assertIllegalState(() -> version(VersionStatus.OWNER_CONFIRMED, SENT, CONFIRMED, null, SIGNED));
        assertIllegalState(() -> version(VersionStatus.DRAFT, null, null, null, SIGNED));
        assertIllegalState(() -> version(VersionStatus.AWAITING_OWNER, SENT, null, null, SIGNED));
        assertIllegalState(() -> version(VersionStatus.OWNER_CONFIRMED, null, null, null, SIGNED));
        assertIllegalState(() -> version(VersionStatus.OWNER_CONFIRMED, SENT, null, null, NOT_SIGNED));
        assertIllegalState(() -> version(VersionStatus.OWNER_REJECTED, SENT, null, null, SIGNED));

        for (VersionStatus status : List.of(VersionStatus.OWNER_CONFIRMED, VersionStatus.ACTIVATED,
                VersionStatus.EFFECTIVE, VersionStatus.LAPSED)) {
            assertSame(SIGNED, assertDoesNotThrow(() -> version(status, SENT, null, null, SIGNED), status.name())
                    .getPaperRecordOrNull());
        }
        assertSame(NOT_SIGNED, version(VersionStatus.OWNER_REJECTED, SENT, null, null, NOT_SIGNED).getPaperRecordOrNull());
        assertNull(AgreementVersion.load("V1", 1, VersionStatus.OWNER_CONFIRMED, PERIOD, "L1", "I1", "S1", CREATED,
                SENT, CONSENT, TERMS, FEE, SENT, CONFIRMED, null).getPaperRecordOrNull());
    }

    @Test
    void copies_sentCopiedAnswered_recordNullDecidedKept() {
        AgreementVersion recorded = version(VersionStatus.OWNER_CONFIRMED, SENT, null, null, SIGNED);
        Instant later = RECORDED_AT.plus(Duration.ofHours(4));

        assertNull(recorded.sent(later).getPaperRecordOrNull());
        assertNull(recorded.copiedAsDraft("V2", 2, "S1", later).getPaperRecordOrNull());
        assertNull(recorded.lapsed(later).getPaperRecordOrNull());
        assertNull(recorded.confirmedBy("O1", AgreementStatement.VERSION, later).getPaperRecordOrNull());

        AgreementVersion activated = recorded.activated(ON_PAPER, true, later);
        assertSame(SIGNED, activated.getPaperRecordOrNull());
        assertSame(SIGNED, activated.started(later).getPaperRecordOrNull());
        assertSame(SIGNED, activated.cancelled(later).getPaperRecordOrNull());
        assertSame(SIGNED, recorded.activated(ON_PAPER, false, later).getPaperRecordOrNull());
        assertSame(SIGNED, recorded.activationRefused(REFUSAL, later).getPaperRecordOrNull());
        AgreementVersion lapsed = recorded.activationLapsed(ACTIVATE_BY);
        assertSame(SIGNED, lapsed.getPaperRecordOrNull());
        assertEquals(ACTIVATE_BY, lapsed.activateByOrNull());
        assertSame(SIGNED, recorded.cancelled(later).getPaperRecordOrNull());
        assertSame(SIGNED, recorded.withDraftContent(PERIOD, CONSENT, TERMS, FEE, later).getPaperRecordOrNull());
    }

    @Test
    void checkActivation_callTimeNeedsPaperDocumentNeedsOwnerAnswer() {
        assertEquals(CALLED_AT, version(VersionStatus.ACTIVATED, SENT, null, ON_PAPER, SIGNED).getActivationOrNull()
                .ownerCalledAtOrNull());
        assertDoesNotThrow(() -> version(VersionStatus.EFFECTIVE, SENT, CONFIRMED, ON_DOCUMENT, null));

        assertThrows(IllegalArgumentException.class,
                () -> version(VersionStatus.ACTIVATED, SENT, null, ON_DOCUMENT, SIGNED));
        assertThrows(IllegalArgumentException.class,
                () -> version(VersionStatus.ACTIVATED, SENT, CONFIRMED, ON_PAPER, null));
        assertThrows(IllegalArgumentException.class,
                () -> version(VersionStatus.ACTIVATED, SENT, null, ON_PAPER, null));

        assertDoesNotThrow(() -> version(VersionStatus.ACTIVATION_REFUSED, SENT, null, REFUSAL, SIGNED));
        assertDoesNotThrow(() -> version(VersionStatus.ACTIVATION_REFUSED, SENT, CONFIRMED, REFUSAL, null));
        assertThrows(IllegalArgumentException.class,
                () -> version(VersionStatus.ACTIVATION_REFUSED, SENT, null, REFUSAL, null));
    }

    private static AgreementVersion awaiting() {
        return version(VersionStatus.AWAITING_OWNER, SENT, null, null, null);
    }

    private static AgreementVersion version(VersionStatus status, Instant sentAtOrNull, OwnerAnswer answerOrNull,
                                            ActivationDecision decisionOrNull, PaperRecord recordOrNull) {
        return AgreementVersion.load("V1", 1, status, PERIOD, "L1", "I1", "S1", CREATED, SENT, CONSENT, TERMS, FEE,
                sentAtOrNull, answerOrNull, decisionOrNull, recordOrNull);
    }

    private static void assertIllegalState(Executable call) {
        assertThrows(IllegalStateException.class, call);
    }
}
