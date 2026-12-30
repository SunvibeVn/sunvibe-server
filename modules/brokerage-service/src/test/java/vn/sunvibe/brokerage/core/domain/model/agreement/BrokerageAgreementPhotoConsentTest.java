package vn.sunvibe.brokerage.core.domain.model.agreement;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import vn.sunvibe.brokerage.core.domain.model.owner.OwnerRef;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The latest photo withdrawal dates of an agreement (brokerage-agreement US-7 AC-1, BR-9, E-17; E05-S9b spec S9b-D1,
 * S9b-D3; WD-3, WD-5, WD-6): recorded on every agreement that has not ended without changing anything else, and kept by
 * every transition, since a save writes the whole row. The two dates differ, so a swapped pair fails too.
 */
class BrokerageAgreementPhotoConsentTest {

    private static final Instant NOW = Instant.parse("2027-01-10T03:00:00.123456Z");
    private static final Instant CREATED = NOW.minus(Duration.ofDays(30));
    private static final Instant SENT = NOW.minus(Duration.ofDays(2));
    private static final Instant CONFIRMED_AT = NOW.minus(Duration.ofDays(1));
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
    private static final ActivationDecision ACTIVATION = ActivationDecision.activated("M1", CONFIRMED_AT,
            ActivationStatement.VERSION, new SignedDocument("HDMG-1", LocalDate.parse("2027-01-08"), "A", "B"));
    private static final PaperDocument PAPER = new PaperDocument(PaperDocumentType.CONTRACT, "HDMG-1",
            LocalDate.parse("2027-01-08"), "Nguyen Van A", "Tran B", "Giam doc");
    private static final AgreementTermination WITHDREW = new AgreementTermination(TerminationType.OWNER_WITHDREW,
            LocalDate.parse("2027-01-09"), WithdrawalChannel.PHONE_CALL, null, null, NOW);
    private static final PhotoConsentWithdrawals DATES =
            new PhotoConsentWithdrawals(LocalDate.parse("2027-01-06"), LocalDate.parse("2027-01-04"));

    /** Every transition of the aggregate from an agreement it applies to. */
    private enum Transition {
        EDIT(() -> agreement(AgreementStatus.DRAFTING, draft()),
                before -> before.editDraft(RUNNING, CONSENT, TERMS, FEE, NOW)),
        LOCK_FOR_SIGNING(() -> agreement(AgreementStatus.DRAFTING, draft()), before -> before.sendDraft(NOW)),
        PAPER_RECORD(() -> agreement(AgreementStatus.AWAITING_CONFIRMATION, awaitingOwner()),
                before -> before.recordSignedPaper(1, PaperRecord.signed("S1", NOW, RecordingStatement.VERSION, PAPER),
                        NOW)),
        NOT_SIGNED(() -> agreement(AgreementStatus.AWAITING_CONFIRMATION, awaitingOwner()),
                before -> before.recordNotSigned(1, PaperRecord.notSigned("S1", NOW, null), NOW)),
        OWNER_CONFIRMS(() -> agreement(AgreementStatus.AWAITING_CONFIRMATION, awaitingOwner()),
                before -> before.confirmByOwner(1, "O1", AgreementStatement.VERSION, NOW)),
        OWNER_REJECTS(() -> agreement(AgreementStatus.AWAITING_CONFIRMATION, awaitingOwner()),
                before -> before.rejectByOwner(1, "O1", null, NOW)),
        ACTIVATE(() -> agreement(AgreementStatus.AWAITING_CONFIRMATION, ownerConfirmed()),
                before -> before.activate(1, ACTIVATION, NOW)),
        REFUSE_ACTIVATION(() -> agreement(AgreementStatus.AWAITING_CONFIRMATION, ownerConfirmed()),
                before -> before.refuseActivation(1, ActivationDecision.refused("M1", NOW,
                        ActivationRefusalType.RECORD_WRONG, null), NOW)),
        LAPSE(() -> agreement(AgreementStatus.AWAITING_CONFIRMATION, awaitingOwner()),
                before -> before.withDueLapse(SENT.plus(Duration.ofDays(8)))),
        START(() -> agreement(AgreementStatus.ACTIVE, activated(RUNNING)), before -> before.withDueStart(NOW)),
        SUSPEND(() -> agreement(AgreementStatus.ACTIVE, effective()), before -> before.suspend(NOW)),
        RELEASE(() -> agreement(AgreementStatus.SUSPENDED, effective()), before -> before.releaseSuspension(NOW)),
        TERMINATE(() -> agreement(AgreementStatus.ACTIVE, effective()), before -> before.terminate(WITHDREW, NOW)),
        CANCEL(() -> agreement(AgreementStatus.DRAFTING, draft()), before -> before.cancel(NOW)),
        EXPIRE(() -> agreement(AgreementStatus.ACTIVE, effective()),
                before -> before.withDueExpiry(Instant.parse("2028-01-01T03:00:00Z"))),
        NEW_DRAFT(() -> agreement(AgreementStatus.DRAFTING, version(VersionStatus.LAPSED, AHEAD, SENT, null, null)),
                before -> before.openDraft("V2", "S1", NOW)),
        EFFECTIVE_AT(() -> agreement(AgreementStatus.ACTIVE, activated(RUNNING)),
                before -> before.effectiveAt(Instant.parse("2028-01-01T03:00:00Z")));

        private final Supplier<BrokerageAgreement> before;
        private final UnaryOperator<BrokerageAgreement> apply;

        Transition(Supplier<BrokerageAgreement> before, UnaryOperator<BrokerageAgreement> apply) {
            this.before = before;
            this.apply = apply;
        }
    }

    /** WD-5: a new agreement and one loaded by the shorter forms hold no withdrawal. */
    @Test
    void createAndOldLoads_none() {
        BrokerageAgreement created = BrokerageAgreement.create("A1", "U1", "P101", "P1", TransactionType.LONG_TERM_RENT,
                OwnerRef.user("O1"), "L1", "I1", "V1", AHEAD, "S1", NOW);
        BrokerageAgreement loaded = BrokerageAgreement.load("A1", "U1", "P101", "P1", TransactionType.LONG_TERM_RENT,
                "O1", "L1", AgreementStatus.ACTIVE, "S1", CREATED, CREATED, 7L, List.of(effective()));
        BrokerageAgreement ended = BrokerageAgreement.load("A1", "U1", "P101", "P1", TransactionType.LONG_TERM_RENT,
                "O1", "L1", AgreementStatus.TERMINATED, "S1", CREATED, CREATED, 7L, List.of(effective()), NOW, WITHDREW);

        for (BrokerageAgreement agreement : List.of(created, loaded, ended)) {
            assertEquals(PhotoConsentWithdrawals.NONE, agreement.getPhotoConsentWithdrawals());
        }
    }

    @Test
    void load_withDates_kept() {
        assertEquals(DATES, agreement(AgreementStatus.ACTIVE, effective()).getPhotoConsentWithdrawals());
        assertEquals(DATES, ended(AgreementStatus.TERMINATED, WITHDREW).getPhotoConsentWithdrawals());
        assertThrows(IllegalStateException.class, () -> BrokerageAgreement.load("A1", "U1", "P101", "P1",
                TransactionType.LONG_TERM_RENT, OwnerRef.user("O1"), "L1", AgreementStatus.ACTIVE, "S1", CREATED, CREATED,
                7L, List.of(effective()), null, null, null));
    }

    /** WD-3: recording works on every agreement that has not ended and changes the dates and the update time only. */
    @Test
    void record_unfinishedStates_datesSetNothingElseChanged() {
        PhotoConsentWithdrawal exterior = withdrawal(PhotoConsentWithdrawalType.EXTERIOR, "2027-01-09");
        for (BrokerageAgreement before : List.of(agreement(AgreementStatus.DRAFTING, draft()),
                agreement(AgreementStatus.AWAITING_CONFIRMATION, awaitingOwner()),
                agreement(AgreementStatus.ACTIVE, activated(AHEAD)), agreement(AgreementStatus.ACTIVE, effective()),
                agreement(AgreementStatus.SUSPENDED, effective()))) {
            String state = before.getStatus().name();

            BrokerageAgreement recorded = before.recordPhotoConsentWithdrawal(exterior, NOW);

            assertEquals(new PhotoConsentWithdrawals(LocalDate.parse("2027-01-06"), LocalDate.parse("2027-01-09")),
                    recorded.getPhotoConsentWithdrawals(), state);
            assertEquals(NOW, recorded.getUpdatedAt(), state);
            assertEquals(before.getStatus(), recorded.getStatus(), state);
            assertEquals(before.getVersions(), recorded.getVersions(), state);
            assertNull(recorded.getEndedAtOrNull(), state);
            assertNull(recorded.getTerminationOrNull(), state);
            assertEquals(List.of("A1", "U1", "P101", "P1", "O1", "L1", "S1"), List.of(recorded.getId(),
                    recorded.getUnitId(), recorded.getUnitCodeOrNull(), recorded.getPropertyId(),
                    recorded.getOwnerUserIdOrNull(), recorded.getBasisLeadId(), recorded.getCreatedByUserId()), state);
            assertEquals(CREATED, recorded.getCreatedAt(), state);
            assertEquals(7L, recorded.getRowVersionOrNull(), state);
        }
    }

    @Test
    void record_finishedStates_illegalState() {
        PhotoConsentWithdrawal both = withdrawal(PhotoConsentWithdrawalType.BOTH, "2027-01-09");
        for (BrokerageAgreement finished : List.of(ended(AgreementStatus.EXPIRED, null),
                ended(AgreementStatus.TERMINATED, WITHDREW), ended(AgreementStatus.CANCELLED, null))) {
            assertThrows(IllegalStateException.class, () -> finished.recordPhotoConsentWithdrawal(both, NOW),
                    finished.getStatus().name());
        }
    }

    /** WD-6 (brokerage-agreement E-17): no command makes a record's dates disappear. */
    @ParameterizedTest
    @EnumSource(Transition.class)
    void eachTransition_twoDifferentDates_kept(Transition transition) {
        BrokerageAgreement before = transition.before.get();
        assertSame(DATES, before.getPhotoConsentWithdrawals());

        BrokerageAgreement after = transition.apply.apply(before);

        assertNotSame(before, after);
        assertEquals(DATES, after.getPhotoConsentWithdrawals());
    }

    private static PhotoConsentWithdrawal withdrawal(PhotoConsentWithdrawalType type, String reportedOn) {
        return new PhotoConsentWithdrawal(type, LocalDate.parse(reportedOn), WithdrawalChannel.MESSAGE, "The owner wrote.",
                "S1", NOW);
    }

    private static BrokerageAgreement agreement(AgreementStatus status, AgreementVersion version) {
        return BrokerageAgreement.load("A1", "U1", "P101", "P1", TransactionType.LONG_TERM_RENT, OwnerRef.user("O1"), "L1",
                status, "S1", CREATED, CREATED, 7L, List.of(version), null, null, DATES);
    }

    private static BrokerageAgreement ended(AgreementStatus status, AgreementTermination terminationOrNull) {
        return BrokerageAgreement.load("A1", "U1", "P101", "P1", TransactionType.LONG_TERM_RENT, OwnerRef.user("O1"), "L1",
                status, "S1", CREATED, CREATED, 7L, List.of(effective()), NOW, terminationOrNull, DATES);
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

    private static AgreementVersion activated(AgreementPeriod period) {
        return version(VersionStatus.ACTIVATED, period, SENT, CONFIRMED, ACTIVATION);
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
