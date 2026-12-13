package vn.sunvibe.brokerage.core.domain.model.agreement;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The photo withdrawal dates on the aggregate (brokerage-agreement BR-9, BR-17; E05-S9a spec S9a-D1, S9a-D3; WD-3, WD-5,
 * WD-6): recorded on an agreement that has not ended with nothing else changed, refused on one that ended, none on a new
 * or an older load, and kept by every other transition.
 */
class BrokerageAgreementPhotoConsentTest {

    private static final Instant NOW = Instant.parse("2027-01-10T03:00:00.123456Z");
    private static final Instant CREATED = NOW.minus(Duration.ofDays(30));
    private static final Instant SENT = NOW.minus(Duration.ofDays(2));
    private static final Instant CONFIRMED_AT = NOW.minus(Duration.ofDays(1));
    private static final Instant AFTER_START = Instant.parse("2027-02-02T00:00:00Z");
    private static final Instant AFTER_END = Instant.parse("2028-01-02T00:00:00Z");
    private static final AgreementPeriod AHEAD =
            new AgreementPeriod(LocalDate.parse("2027-02-01"), LocalDate.parse("2027-12-31"));
    private static final AgreementPeriod RUNNING =
            new AgreementPeriod(LocalDate.parse("2027-01-01"), LocalDate.parse("2027-12-31"));
    private static final PhotoConsent CONSENT = new PhotoConsent(true, true);
    private static final VersionTerms TERMS = new VersionTerms(8_000_000L,
            new TermsDeposit(DepositBasis.MONTHS, 2, null), 12, 1, List.of());
    private static final BrokerageFee FEE = new BrokerageFee(FeeFormula.of(FeeFormulaType.FIXED_AMOUNT, null,
            2_000_000L, null), 7, FeeFormula.of(FeeFormulaType.NOT_CHARGED, null, null, null),
            new EarlyLeaseEndRefund(EarlyLeaseEndType.NO_REFUND, null, null), 90);
    private static final OwnerAnswer CONFIRMED = OwnerAnswer.confirmed("O1", AgreementStatement.VERSION, CONFIRMED_AT);
    private static final OwnerAnswer REJECTED = OwnerAnswer.rejected("O1", "The rent is too low.", CONFIRMED_AT);
    private static final ActivationDecision ACTIVATION = ActivationDecision.activated("M1", CONFIRMED_AT,
            ActivationStatement.VERSION, new SignedDocument("HDMG-1", LocalDate.parse("2027-01-09"), "A", "B"));
    private static final AgreementTermination WITHDREW = new AgreementTermination(TerminationType.OWNER_WITHDREW,
            LocalDate.parse("2027-01-09"), WithdrawalChannel.PHONE_CALL, null, null, NOW);
    private static final PaperDocument PAPER = new PaperDocument(PaperDocumentType.CONTRACT, "HDMG-1",
            LocalDate.parse("2027-01-09"), "Nguyen Van A", "Tran B", "Giam doc");
    private static final LocalDate REPORTED = LocalDate.parse("2027-01-09");
    private static final PhotoConsentWithdrawal WITHDRAWAL = PhotoConsentWithdrawal.of(
            PhotoConsentWithdrawalType.INTERIOR, REPORTED, WithdrawalChannel.PHONE_CALL, "Owner called the Sale.",
            AgreementVersion.todayInVietnam(NOW), "S1", NOW);
    private static final PhotoConsentWithdrawals BOTH_DATES =
            new PhotoConsentWithdrawals(LocalDate.parse("2027-01-05"), LocalDate.parse("2027-01-07"));

    @Test
    void recordPhotoConsentWithdrawal_unfinished_datesSetNothingElseChanged() {
        for (BrokerageAgreement agreement : List.of(load(AgreementStatus.DRAFTING, draft()),
                load(AgreementStatus.AWAITING_CONFIRMATION, awaitingOwner()), load(AgreementStatus.ACTIVE, effective()),
                load(AgreementStatus.SUSPENDED, effective()))) {
            String name = agreement.getStatus().name();

            BrokerageAgreement recorded = agreement.recordPhotoConsentWithdrawal(WITHDRAWAL, NOW);

            assertEquals(PhotoConsentWithdrawals.NONE.with(PhotoConsentWithdrawalType.INTERIOR, REPORTED),
                    recorded.getPhotoConsentWithdrawals(), name);
            assertEquals(NOW, recorded.getUpdatedAt(), name);
            assertEquals(agreement.getStatus(), recorded.getStatus(), name);
            assertEquals(agreement.getVersions(), recorded.getVersions(), name);
            assertEquals(agreement.getEndedAtOrNull(), recorded.getEndedAtOrNull(), name);
            assertEquals(agreement.getTerminationOrNull(), recorded.getTerminationOrNull(), name);
            assertEquals(agreement.getRowVersionOrNull(), recorded.getRowVersionOrNull(), name);
            assertEquals(agreement.getCreatedAt(), recorded.getCreatedAt(), name);
            assertEquals(agreement.getBasisLeadId(), recorded.getBasisLeadId(), name);
            assertEquals(PhotoConsentWithdrawals.NONE, agreement.getPhotoConsentWithdrawals(), name);
        }

        BrokerageAgreement both = load(AgreementStatus.ACTIVE, effective(), BOTH_DATES)
                .recordPhotoConsentWithdrawal(WITHDRAWAL, NOW);
        assertEquals(new PhotoConsentWithdrawals(REPORTED, BOTH_DATES.exteriorReportedOnOrNull()),
                both.getPhotoConsentWithdrawals());
    }

    @Test
    void recordPhotoConsentWithdrawal_finished_illegalState() {
        List<BrokerageAgreement> finished = List.of(
                BrokerageAgreement.load("A1", "U1", "P101", "P1", TransactionType.LONG_TERM_RENT, "O1", "L1",
                        AgreementStatus.EXPIRED, "S1", CREATED, CREATED, 7L, List.of(effective()), NOW, null),
                BrokerageAgreement.load("A1", "U1", "P101", "P1", TransactionType.LONG_TERM_RENT, "O1", "L1",
                        AgreementStatus.TERMINATED, "S1", CREATED, CREATED, 7L, List.of(effective()), NOW, WITHDREW),
                BrokerageAgreement.load("A1", "U1", "P101", "P1", TransactionType.LONG_TERM_RENT, "O1", "L1",
                        AgreementStatus.CANCELLED, "S1", CREATED, CREATED, 7L,
                        List.of(version(VersionStatus.CANCELLED, AHEAD, null, null, null)), NOW, null));

        for (BrokerageAgreement agreement : finished) {
            assertThrows(IllegalStateException.class, () -> agreement.recordPhotoConsentWithdrawal(WITHDRAWAL, NOW),
                    agreement.getStatus().name());
        }
    }

    @Test
    void createAndOldLoads_none_sixteenArgumentLoadKeepsTheValue() {
        BrokerageAgreement created = BrokerageAgreement.create("A1", "U1", "P101", "P1", TransactionType.LONG_TERM_RENT,
                "O1", "L1", "I1", "V1", AHEAD, "S1", NOW);
        BrokerageAgreement thirteen = load(AgreementStatus.DRAFTING, draft());
        BrokerageAgreement fifteen = BrokerageAgreement.load("A1", "U1", "P101", "P1", TransactionType.LONG_TERM_RENT,
                "O1", "L1", AgreementStatus.TERMINATED, "S1", CREATED, CREATED, 7L, List.of(effective()), NOW,
                WITHDREW);
        BrokerageAgreement sixteen = load(AgreementStatus.ACTIVE, effective(), BOTH_DATES);

        assertSame(PhotoConsentWithdrawals.NONE, created.getPhotoConsentWithdrawals());
        assertSame(PhotoConsentWithdrawals.NONE, thirteen.getPhotoConsentWithdrawals());
        assertSame(PhotoConsentWithdrawals.NONE, fifteen.getPhotoConsentWithdrawals());
        assertSame(BOTH_DATES, sixteen.getPhotoConsentWithdrawals());
        assertThrows(IllegalStateException.class, () -> load(AgreementStatus.ACTIVE, effective(), null));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("transitions")
    void transitions_bothDatesHeld_keptByEveryCopy(String name, BrokerageAgreement loaded,
                                                   UnaryOperator<BrokerageAgreement> transition) {
        BrokerageAgreement after = transition.apply(loaded);

        assertNotSame(loaded, after, name);
        assertEquals(BOTH_DATES, after.getPhotoConsentWithdrawals(), name);
    }

    static Stream<Arguments> transitions() {
        return Stream.of(
                Arguments.of("edit", load(AgreementStatus.DRAFTING, draft(), BOTH_DATES),
                        (UnaryOperator<BrokerageAgreement>) a -> a.editDraft(AHEAD, CONSENT, TERMS, FEE, NOW)),
                Arguments.of("lock", load(AgreementStatus.DRAFTING, draft(), BOTH_DATES),
                        (UnaryOperator<BrokerageAgreement>) a -> a.sendDraft(NOW)),
                Arguments.of("owner confirm", load(AgreementStatus.AWAITING_CONFIRMATION, awaitingOwner(), BOTH_DATES),
                        (UnaryOperator<BrokerageAgreement>) a -> a.confirmByOwner(1, "O1", AgreementStatement.VERSION,
                                NOW)),
                Arguments.of("owner reject", load(AgreementStatus.AWAITING_CONFIRMATION, awaitingOwner(), BOTH_DATES),
                        (UnaryOperator<BrokerageAgreement>) a -> a.rejectByOwner(1, "O1", null, NOW)),
                Arguments.of("paper record", load(AgreementStatus.AWAITING_CONFIRMATION, awaitingOwner(), BOTH_DATES),
                        (UnaryOperator<BrokerageAgreement>) a -> a.recordSignedPaper(1,
                                PaperRecord.signed("S1", NOW, RecordingStatement.VERSION, PAPER), NOW)),
                Arguments.of("not signed", load(AgreementStatus.AWAITING_CONFIRMATION, awaitingOwner(), BOTH_DATES),
                        (UnaryOperator<BrokerageAgreement>) a -> a.recordNotSigned(1,
                                PaperRecord.notSigned("S1", NOW, null), NOW)),
                Arguments.of("activate", load(AgreementStatus.AWAITING_CONFIRMATION, ownerConfirmed(), BOTH_DATES),
                        (UnaryOperator<BrokerageAgreement>) a -> a.activate(1, ActivationDecision.activated("M1", NOW,
                                ActivationStatement.VERSION, new SignedDocument("HDMG-1", LocalDate.parse("2027-01-09"),
                                        "A", "B")), NOW)),
                Arguments.of("refuse", load(AgreementStatus.AWAITING_CONFIRMATION, ownerConfirmed(), BOTH_DATES),
                        (UnaryOperator<BrokerageAgreement>) a -> a.refuseActivation(1, ActivationDecision.refused("M1",
                                NOW, ActivationRefusalType.DOCUMENT_DIFFERS, null), NOW)),
                Arguments.of("lapse", load(AgreementStatus.AWAITING_CONFIRMATION, awaitingOwner(), BOTH_DATES),
                        (UnaryOperator<BrokerageAgreement>) a -> a.withDueLapse(SENT.plus(Duration.ofDays(8)))),
                Arguments.of("start", load(AgreementStatus.ACTIVE, activated(), BOTH_DATES),
                        (UnaryOperator<BrokerageAgreement>) a -> a.withDueStart(AFTER_START)),
                Arguments.of("suspend", load(AgreementStatus.ACTIVE, effective(), BOTH_DATES),
                        (UnaryOperator<BrokerageAgreement>) a -> a.suspend(NOW)),
                Arguments.of("release", load(AgreementStatus.SUSPENDED, effective(), BOTH_DATES),
                        (UnaryOperator<BrokerageAgreement>) a -> a.releaseSuspension(NOW)),
                Arguments.of("terminate", load(AgreementStatus.ACTIVE, effective(), BOTH_DATES),
                        (UnaryOperator<BrokerageAgreement>) a -> a.terminate(WITHDREW, NOW)),
                Arguments.of("cancel", load(AgreementStatus.DRAFTING, draft(), BOTH_DATES),
                        (UnaryOperator<BrokerageAgreement>) a -> a.cancel(NOW)),
                Arguments.of("expire", load(AgreementStatus.ACTIVE, effective(), BOTH_DATES),
                        (UnaryOperator<BrokerageAgreement>) a -> a.withDueExpiry(AFTER_END)),
                Arguments.of("new draft", load(AgreementStatus.DRAFTING, rejected(), BOTH_DATES),
                        (UnaryOperator<BrokerageAgreement>) a -> a.openDraft("V2", "S1", NOW)),
                Arguments.of("effectiveAt", load(AgreementStatus.ACTIVE, activated(), BOTH_DATES),
                        (UnaryOperator<BrokerageAgreement>) a -> a.effectiveAt(AFTER_END)));
    }

    private static BrokerageAgreement load(AgreementStatus status, AgreementVersion version) {
        return BrokerageAgreement.load("A1", "U1", "P101", "P1", TransactionType.LONG_TERM_RENT, "O1", "L1", status,
                "S1", CREATED, CREATED, 7L, List.of(version));
    }

    private static BrokerageAgreement load(AgreementStatus status, AgreementVersion version,
                                           PhotoConsentWithdrawals withdrawals) {
        return BrokerageAgreement.load("A1", "U1", "P101", "P1", TransactionType.LONG_TERM_RENT, "O1", "L1", status,
                "S1", CREATED, CREATED, 7L, List.of(version), null, null, withdrawals);
    }

    private static AgreementVersion draft() {
        return version(VersionStatus.DRAFT, AHEAD, null, null, null);
    }

    private static AgreementVersion awaitingOwner() {
        return version(VersionStatus.AWAITING_OWNER, AHEAD, SENT, null, null);
    }

    private static AgreementVersion ownerConfirmed() {
        return version(VersionStatus.OWNER_CONFIRMED, AHEAD, SENT, CONFIRMED, null);
    }

    private static AgreementVersion rejected() {
        return version(VersionStatus.OWNER_REJECTED, AHEAD, SENT, REJECTED, null);
    }

    private static AgreementVersion activated() {
        return version(VersionStatus.ACTIVATED, AHEAD, SENT, CONFIRMED, ACTIVATION);
    }

    private static AgreementVersion effective() {
        return version(VersionStatus.EFFECTIVE, RUNNING, SENT, CONFIRMED, ACTIVATION);
    }

    private static AgreementVersion version(VersionStatus status, AgreementPeriod period, Instant sentAt,
                                            OwnerAnswer answer, ActivationDecision activation) {
        return AgreementVersion.load("V1", 1, status, period, "L1", "I1", "S1", CREATED, CREATED, CONSENT, TERMS, FEE,
                sentAt, answer, activation);
    }
}
