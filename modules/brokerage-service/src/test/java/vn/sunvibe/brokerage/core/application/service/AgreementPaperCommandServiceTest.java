package vn.sunvibe.brokerage.core.application.service;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.brokerage.core.application.command.AgreementActivateCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementNotSignedCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementPaperItemInput;
import vn.sunvibe.brokerage.core.application.command.AgreementPaperRecordCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementRefuseActivationCommand;
import vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException;
import vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException.Entry;
import vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException.Reason;
import vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException;
import vn.sunvibe.brokerage.core.application.shared.external.property.IntakeBasisFacts;
import vn.sunvibe.brokerage.core.application.shared.external.property.IntakeBasisFacts.Holding;
import vn.sunvibe.brokerage.core.application.shared.external.property.IntakeBasisFacts.Unit;
import vn.sunvibe.brokerage.core.application.shared.external.property.OwnerIdentityFacts;
import vn.sunvibe.brokerage.core.application.usecase.StaffViewer;
import vn.sunvibe.brokerage.core.domain.exception.AgreementContentException;
import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationDecision;
import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationRefusalType;
import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementEventType;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementPeriod;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementVersion;
import vn.sunvibe.brokerage.core.domain.model.agreement.BrokerageAgreement;
import vn.sunvibe.brokerage.core.domain.model.agreement.BrokerageFee;
import vn.sunvibe.brokerage.core.domain.model.agreement.ChargeUnit;
import vn.sunvibe.brokerage.core.domain.model.agreement.DepositBasis;
import vn.sunvibe.brokerage.core.domain.model.agreement.EarlyLeaseEndRefund;
import vn.sunvibe.brokerage.core.domain.model.agreement.EarlyLeaseEndType;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeBasis;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeFormula;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeFormulaType;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeTier;
import vn.sunvibe.brokerage.core.domain.model.agreement.MandatoryFee;
import vn.sunvibe.brokerage.core.domain.model.agreement.OwnerAnswer;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperActivationStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperDocument;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperDocumentType;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperRecord;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsent;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawals;
import vn.sunvibe.brokerage.core.domain.model.agreement.RecordingStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.TermsDeposit;
import vn.sunvibe.brokerage.core.domain.model.agreement.TransactionType;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionTerms;
import vn.sunvibe.brokerage.core.domain.model.owner.OwnerRef;
import vn.sunvibe.brokerage.core.domain.repository.AgreementDomainRepository;
import vn.sunvibe.brokerage.core.testsupport.FixedAgreementSwitches;
import vn.sunvibe.brokerage.core.testsupport.InMemoryAgreementRepository;
import vn.sunvibe.brokerage.core.testsupport.InMemoryAgreementSuspensionRepository;
import vn.sunvibe.brokerage.core.testsupport.InMemoryBasisLeadPort;
import vn.sunvibe.brokerage.core.testsupport.InMemoryIntakeBasisPort;
import vn.sunvibe.brokerage.core.testsupport.InMemoryPhotoConsentWithdrawalRepository;
import vn.sunvibe.brokerage.core.testsupport.NoDatabaseTransactions;
import vn.sunvibe.brokerage.core.testsupport.NoLockWaits;
import vn.sunvibe.brokerage.core.testsupport.RecordingAccountPasswordPort;
import vn.sunvibe.brokerage.core.testsupport.RecordingAgreementTrail;
import vn.sunvibe.brokerage.core.testsupport.RecordingAgreementTrail.Event;
import vn.sunvibe.brokerage.core.testsupport.RecordingEventOutboxPort;
import vn.sunvibe.brokerage.core.testsupport.RecordingOwnerAccountPort;
import vn.sunvibe.shared.outbox.UnitAdvertisingChangedEvent;
import vn.sunvibe.shared.time.AppClock;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The paper record of a version locked for signing (brokerage-agreement US-2 AC-1, AC-3 to AC-5, BR-10, BR-16, BR-17;
 * E05-S11 spec S11-D4, S11-D5, section 4.9; PR-1 to PR-10, NS-1, NS-2 at unit level; plan S11-P4, S11-P13): the batch
 * record's ten steps in their order, the first failing one answering, every read before the first lead lock, the locks
 * in lead-id order and the updates in agreement-id order; the not-signed command's steps; nothing written on a refusal.
 * The fixtures are dated from the wall clock, which the commands read (AppClock is no seam).
 */
class AgreementPaperCommandServiceTest {

    private static final String LEAD_1 = "L1";
    private static final String LEAD_2 = "L2";
    private static final String HIDDEN_LEAD = "L3";
    private static final String SALE = "S";
    private static final String OTHER_SALE = "S2";
    private static final String MANAGER = "M";
    private static final String OWNER = "O";
    private static final String OTHER_OWNER = "O2";
    private static final StaffViewer VIEWER = new StaffViewer(SALE, Set.of("ROLE_SALE"));
    private static final String A1 = "01JPAPERAGREEMENT000000001";
    private static final String A2 = "01JPAPERAGREEMENT000000002";
    private static final String A3 = "01JPAPERAGREEMENT000000003";
    private static final String UNKNOWN = "01JPAPERAGREEMENT000000009";
    private static final List<Holding> HOLDINGS = List.of(new Holding(new OwnerIdentityFacts("USER", OWNER), "OWNER",
            "UNVERIFIED"));
    private static final LocalDate START = LocalDate.parse("2027-01-01");
    private static final PhotoConsent CONSENT = new PhotoConsent(true, false);
    private static final VersionTerms TERMS = new VersionTerms(8_000_000L,
            new TermsDeposit(DepositBasis.MONTHS, 2, null), 12, 1,
            List.of(new MandatoryFee("Điện", FeeBasis.AMOUNT, 3_500L, ChargeUnit.PER_KWH),
                    new MandatoryFee("Nước", FeeBasis.PROVIDER_TARIFF, null, null)));
    private static final BrokerageFee FEE = new BrokerageFee(
            FeeFormula.of(FeeFormulaType.PERCENT_OF_RENT, List.of(new FeeTier(1, 50), new FeeTier(12, 100)), null, null),
            7, FeeFormula.of(FeeFormulaType.NOT_CHARGED, null, null, null),
            new EarlyLeaseEndRefund(EarlyLeaseEndType.PARTIAL_REFUND, 50, 3), 90);
    private static final LocalDate SIGNED_ON = AgreementVersion.todayInVietnam(clock()).minusDays(1);
    private static final PaperDocument DOCUMENT = new PaperDocument(PaperDocumentType.CONTRACT, "HD-2026/031",
            SIGNED_ON, "Tran Thi B", "Nguyen Van A", "Director");
    /** A ULID: the outbox event of an activation refuses any other unit id. */
    private static final String UNIT = "01JX" + "0".repeat(21) + "1";
    private static final String RECORDER = "LD";
    private static final StaffViewer MANAGER_VIEWER = new StaffViewer(MANAGER, Set.of("ROLE_SALES_MANAGER"));
    private static final String DOCUMENT_NUMBER = "HDMG-2026/014";

    private final List<String> calls = new ArrayList<>();
    private final InMemoryBasisLeadPort leads = new InMemoryBasisLeadPort(calls)
            .lead(LEAD_1, SALE, SALE, OTHER_SALE, MANAGER)
            .lead(LEAD_2, SALE, SALE, OTHER_SALE, MANAGER)
            .lead(HIDDEN_LEAD, OTHER_SALE, OTHER_SALE, MANAGER);
    private final InMemoryIntakeBasisPort bases = new InMemoryIntakeBasisPort(calls)
            .basis(LEAD_1, basis(OWNER, HOLDINGS))
            .basis(LEAD_2, basis(OWNER, HOLDINGS))
            .basis(HIDDEN_LEAD, basis(OWNER, HOLDINGS));
    private final RecordingOwnerAccountPort accounts = new RecordingOwnerAccountPort(calls).answer(OWNER, true);
    private final InMemoryAgreementRepository agreements = new InMemoryAgreementRepository();
    private final RecordingAgreementTrail trail = new RecordingAgreementTrail();
    private final RecordingEventOutboxPort outbox = new RecordingEventOutboxPort();
    private FixedAgreementSwitches switches = new FixedAgreementSwitches();

    private AgreementCommandService service() {
        return new AgreementCommandService(leads, bases, accounts, new IdLoggingAgreementRepository(agreements, calls),
                trail, () -> "01JUNUSEDID000000000000000", switches,
                new RecordingAccountPasswordPort(), new TransactionTemplate(new NoDatabaseTransactions()), outbox,
                new InMemoryAgreementSuspensionRepository(),
                NoLockWaits.transaction(), new NoLockWaits(), new InMemoryPhotoConsentWithdrawalRepository());
    }

    // ==================== the batch record (S11-D4) ====================

    /**
     * PR-1, PR-4, PR-5 (unit part): two versions of one owner, A1 on lead L2 and A2 on lead L1, given as A2 then A1: both
     * recorded with the same document and their own record and row; every read before the first lock, the locks in
     * lead-id order, the updates in agreement-id order (steps 2, 3 and 10 of S11-D4); no outbox append.
     */
    @Test
    void recordPaper_twoVersionsOneOwner_bothRecordedInIdOrder() {
        storeSent(A1, "U1", LEAD_2, OWNER, clock().minus(1, ChronoUnit.HOURS));
        storeSent(A2, "U2", LEAD_1, OWNER, clock().minus(2, ChronoUnit.HOURS));

        service().recordPaper(record(RecordingStatement.VERSION, SIGNED_ON, item(A2, 0L), item(A1, 0L)), VIEWER);

        Instant at = trail.events().getFirst().at();
        assertEquals(List.of(new Event(A1, 1, AgreementEventType.PAPER_RECORDED, SALE, at),
                new Event(A2, 1, AgreementEventType.PAPER_RECORDED, SALE, at)), trail.events());
        assertEquals(List.of("findById " + A1, "findById " + A2, "forUpdate " + LEAD_1 + " " + SALE,
                "forUpdate " + LEAD_2 + " " + SALE, "update " + A1, "update " + A2), calls.stream()
                .filter(call -> call.startsWith("findById") || call.startsWith("forUpdate") || call.startsWith("update"))
                .toList());
        for (String id : List.of(A1, A2)) {
            BrokerageAgreement stored = read(id);
            assertEquals(AgreementStatus.AWAITING_CONFIRMATION, stored.getStatus(), id);
            assertEquals(1L, stored.getRowVersionOrNull(), id);
            assertEquals(at, stored.getUpdatedAt(), id);
            AgreementVersion version = stored.getVersions().getFirst();
            assertEquals(VersionStatus.OWNER_CONFIRMED, version.getStatus(), id);
            assertEquals(PaperRecord.signed(SALE, at, RecordingStatement.VERSION, DOCUMENT),
                    version.getPaperRecordOrNull(), id);
            assertNull(version.getOwnerAnswerOrNull(), id);
            assertEquals(at.plus(Duration.ofDays(14)), version.activateByOrNull(), id);
            assertEquals(TERMS, version.getTerms(), id);
        }
        assertEquals(0, at.getNano() % 1_000);
        assertEquals(List.of(), outbox.events());
        assertEquals(List.of(), trail.accesses());
    }

    /** PR-6 (unit part), step 1: a document signed after today in Vietnam answers 400 before any read. */
    @Test
    void recordPaper_signedAfterToday_documentSignedOnNoRead() {
        storeSent(A1, "U1", LEAD_1, OWNER, clock().minus(1, ChronoUnit.HOURS));
        LocalDate tomorrow = AgreementVersion.todayInVietnam(clock()).plusDays(1);

        AgreementContentException refused = assertThrows(AgreementContentException.class, () -> service()
                .recordPaper(record(RecordingStatement.VERSION, tomorrow, item(A1, 0L)), VIEWER));

        assertEquals("document.signedOn", refused.field());
        assertEquals(List.of(), agreements.calls());
        assertEquals(List.of(), calls);
        assertNothingWritten();
    }

    /**
     * PR-2, PR-3 (unit part), steps 2 and 3: a malformed id answers 404 before any read; an unknown id, and an agreement
     * whose basis lead the actor may not see, answer the same 404 for the whole batch; nothing written.
     */
    @Test
    void recordPaper_unknownOrInvisible_notFound() {
        storeSent(A1, "U1", LEAD_1, OWNER, clock().minus(1, ChronoUnit.HOURS));
        storeSent(A3, "U3", HIDDEN_LEAD, OWNER, clock().minus(1, ChronoUnit.HOURS));

        assertThrows(BrokerageNotFoundException.class, () -> service().recordPaper(
                record(RecordingStatement.VERSION, SIGNED_ON, item(A1, 0L), item("not-an-id", 0L)), VIEWER));
        assertEquals(List.of(), agreements.calls());

        assertThrows(BrokerageNotFoundException.class, () -> service().recordPaper(
                record(RecordingStatement.VERSION, SIGNED_ON, item(A1, 0L), item(UNKNOWN, 0L)), VIEWER));
        assertEquals(0, calls.stream().filter(call -> call.startsWith("forUpdate")).count());

        assertThrows(BrokerageNotFoundException.class, () -> service().recordPaper(
                record(RecordingStatement.VERSION, SIGNED_ON, item(A3, 0L), item(A1, 0L)), VIEWER));
        assertEquals(List.of("forUpdate " + LEAD_1 + " " + SALE, "forUpdate " + HIDDEN_LEAD + " " + SALE),
                calls.stream().filter(call -> call.startsWith("forUpdate")).toList());
        assertNothingWritten();
    }

    /** PR-3 (unit part), step 4: the actor is not the current assignee of one item's lead; 403 without an entry. */
    @Test
    void recordPaper_notAssigneeOfOneLead_assigneeOnly() {
        leads.lead(LEAD_2, OTHER_SALE, SALE, OTHER_SALE, MANAGER);
        storeSent(A1, "U1", LEAD_1, OWNER, clock().minus(1, ChronoUnit.HOURS));
        storeSent(A2, "U2", LEAD_2, OWNER, clock().minus(1, ChronoUnit.HOURS));

        AgreementRefusedException refused = recordRefused(
                record(RecordingStatement.VERSION, SIGNED_ON, item(A1, 0L), item(A2, 0L)), VIEWER);

        assertEquals(Reason.AGREEMENT_ASSIGNEE_ONLY, refused.reason());
        assertEquals(403, refused.reason().status());
        assertEquals(List.of(), refused.entries());
        assertNothingWritten();
    }

    /**
     * PR-7 (unit part), step 5: one {@code versions[i]} entry per item whose version is not waiting for its paper (its 7
     * days passed, or never locked), none for the item that is.
     */
    @Test
    void recordPaper_notAwaiting_entriesPerItem() {
        storeSent(A1, "U1", LEAD_1, OWNER, clock().minus(8, ChronoUnit.DAYS));
        storeDraft(A2, "U2", LEAD_1, OWNER);
        storeSent(A3, "U3", LEAD_2, OWNER, clock().minus(1, ChronoUnit.HOURS));

        AgreementRefusedException refused = recordRefused(
                record(RecordingStatement.VERSION, SIGNED_ON, item(A1, 0L), item(A2, 0L), item(A3, 0L)), VIEWER);

        assertEquals(Reason.AGREEMENT_NOT_AWAITING_PAPER_RECORD, refused.reason());
        assertEquals(409, refused.reason().status());
        assertEquals("This version is not waiting for its signed agreement.", refused.getMessage());
        assertEquals(List.of(new Entry("versions[0]", null), new Entry("versions[1]", null)), refused.entries());
        assertEquals("This version cannot be recorded now.", refused.reason().entryMessageOrNull());
        assertNothingWritten();
    }

    /** PR-8 (unit part), step 6: one {@code versions[i].expectedDataVersion} entry per out-of-date item. */
    @Test
    void recordPaper_staleItem_staleEntries() {
        storeSent(A1, "U1", LEAD_1, OWNER, clock().minus(1, ChronoUnit.HOURS));
        storeSent(A2, "U2", LEAD_2, OWNER, clock().minus(1, ChronoUnit.HOURS));

        AgreementRefusedException refused = recordRefused(
                record(RecordingStatement.VERSION, SIGNED_ON, item(A1, 0L), item(A2, 5L)), VIEWER);

        assertEquals(Reason.CONCURRENT_MODIFICATION, refused.reason());
        assertEquals(List.of(new Entry("versions[1].expectedDataVersion", null)), refused.entries());
        assertNothingWritten();
    }

    /** Step 7: the recording statement the Sale read is not the current one; 409 without an entry. */
    @Test
    void recordPaper_oldStatement_statementOutdated() {
        storeSent(A1, "U1", LEAD_1, OWNER, clock().minus(1, ChronoUnit.HOURS));

        AgreementRefusedException refused = recordRefused(
                record("brokerage-paper-record-2026-11", SIGNED_ON, item(A1, 0L)), VIEWER);

        assertEquals(Reason.AGREEMENT_STATEMENT_OUTDATED, refused.reason());
        assertEquals(List.of(), refused.entries());
        assertNothingWritten();
    }

    /** PR-9 (unit part), step 8: the items name two landlords; 409 without an entry. */
    @Test
    void recordPaper_ownersDiffer_paperOwnersDiffer() {
        storeSent(A1, "U1", LEAD_1, OWNER, clock().minus(1, ChronoUnit.HOURS));
        storeSent(A2, "U2", LEAD_2, OTHER_OWNER, clock().minus(1, ChronoUnit.HOURS));

        AgreementRefusedException refused = recordRefused(
                record(RecordingStatement.VERSION, SIGNED_ON, item(A1, 0L), item(A2, 0L)), VIEWER);

        assertEquals(Reason.AGREEMENT_PAPER_OWNERS_DIFFER, refused.reason());
        assertEquals(409, refused.reason().status());
        assertEquals("These versions are not for the same owner.", refused.getMessage());
        assertEquals(List.of(), refused.entries());
        assertNothingWritten();
    }

    /**
     * RE-5 (brokerage-agreement BR-1, US-2 AC-4): an account and a landlord record whose ids are one string are two
     * landlords, so one document does not cover both, and nothing is written.
     */
    @Test
    void recordPaper_accountAndRecordOfOneId_paperOwnersDiffer() {
        storeSent(A1, "U1", LEAD_1, OWNER, clock().minus(1, ChronoUnit.HOURS));
        storeSentOfRecord(A2, "U2", LEAD_2, OWNER, clock().minus(1, ChronoUnit.HOURS));

        AgreementRefusedException refused = recordRefused(
                record(RecordingStatement.VERSION, SIGNED_ON, item(A1, 0L), item(A2, 0L)), VIEWER);

        assertEquals(Reason.AGREEMENT_PAPER_OWNERS_DIFFER, refused.reason());
        assertEquals(List.of(), refused.entries());
        assertNothingWritten();
    }

    /**
     * PR-10 (unit part), step 9: the E05-S1 check on each version's own basis; the declared owner of A1's basis is no
     * longer the agreement's owner party, so A1's item answers OWNER.
     */
    @Test
    void recordPaper_notEligible_reasonGroupsPerItem() {
        bases.basis(LEAD_2, basis(OTHER_OWNER, List.of(new Holding(new OwnerIdentityFacts("USER", OTHER_OWNER), "OWNER",
                "UNVERIFIED"))));
        accounts.answer(OTHER_OWNER, true);
        storeSent(A1, "U1", LEAD_2, OWNER, clock().minus(1, ChronoUnit.HOURS));
        storeSent(A2, "U2", LEAD_1, OWNER, clock().minus(1, ChronoUnit.HOURS));

        AgreementRefusedException refused = recordRefused(
                record(RecordingStatement.VERSION, SIGNED_ON, item(A1, 0L), item(A2, 0L)), VIEWER);

        assertEquals(Reason.AGREEMENT_NOT_ELIGIBLE, refused.reason());
        assertEquals(List.of(new Entry("versions[0].reasonGroups.OWNER", null)), refused.entries());
        assertNothingWritten();
    }

    /** The order of S11-D4: a batch failing at step 5 and at step 6 answers step 5's refusal. */
    @Test
    void recordPaper_staleAndNotAwaiting_notAwaitingFirst() {
        storeSent(A1, "U1", LEAD_1, OWNER, clock().minus(1, ChronoUnit.HOURS));
        storeSent(A2, "U2", LEAD_2, OWNER, clock().minus(8, ChronoUnit.DAYS));

        AgreementRefusedException refused = recordRefused(
                record("brokerage-paper-record-2026-11", SIGNED_ON, item(A1, 3L), item(A2, 0L)), VIEWER);

        assertEquals(Reason.AGREEMENT_NOT_AWAITING_PAPER_RECORD, refused.reason());
        assertEquals(List.of(new Entry("versions[1]", null)), refused.entries());
        assertNothingWritten();
    }

    // ==================== the not-signed command (S11-D5) ====================

    /**
     * NS-1 (unit part): the version OWNER_REJECTED with its NOT_SIGNED record and trimmed reason, the agreement drafting
     * again, one OWNER_NOT_SIGNED row; without a reason the record holds none.
     */
    @Test
    void recordNotSigned_answerable_rejectedWithRow() {
        storeSent(A1, "U1", LEAD_1, OWNER, clock().minus(1, ChronoUnit.HOURS));
        storeSent(A2, "U2", LEAD_2, OWNER, clock().minus(1, ChronoUnit.HOURS));

        service().recordNotSigned(new AgreementNotSignedCommand(A1, 0L, 1, "  The owner wants a higher rent.  "), VIEWER);
        service().recordNotSigned(new AgreementNotSignedCommand(A2, 0L, 1, null), VIEWER);

        Instant first = trail.events().getFirst().at();
        Instant second = trail.events().get(1).at();
        assertEquals(List.of(new Event(A1, 1, AgreementEventType.OWNER_NOT_SIGNED, SALE, first),
                new Event(A2, 1, AgreementEventType.OWNER_NOT_SIGNED, SALE, second)), trail.events());
        BrokerageAgreement withReason = read(A1);
        assertEquals(AgreementStatus.DRAFTING, withReason.getStatus());
        assertEquals(1L, withReason.getRowVersionOrNull());
        assertEquals(first, withReason.getUpdatedAt());
        AgreementVersion rejected = withReason.getVersions().getFirst();
        assertEquals(VersionStatus.OWNER_REJECTED, rejected.getStatus());
        assertEquals(PaperRecord.notSigned(SALE, first, "The owner wants a higher rent."),
                rejected.getPaperRecordOrNull());
        assertNull(rejected.getOwnerAnswerOrNull());
        AgreementVersion withoutReason = read(A2).getVersions().getFirst();
        assertEquals(AgreementStatus.DRAFTING, read(A2).getStatus());
        assertEquals(PaperRecord.notSigned(SALE, second, null), withoutReason.getPaperRecordOrNull());
        assertNull(withoutReason.getPaperRecordOrNull().notSignedReasonOrNull());
        assertEquals(List.of(), outbox.events());
        assertEquals(List.of(), trail.accesses());
    }

    /** NS-2 (unit part): a reason over 500 UTF-16 units answers 400 on reason before any read. */
    @Test
    void recordNotSigned_reasonOver500_reasonNoRead() {
        storeSent(A1, "U1", LEAD_1, OWNER, clock().minus(1, ChronoUnit.HOURS));

        AgreementContentException refused = assertThrows(AgreementContentException.class, () -> service()
                .recordNotSigned(new AgreementNotSignedCommand(A1, 0L, 1, "x".repeat(501)), VIEWER));

        assertEquals("reason", refused.field());
        assertEquals(List.of(), agreements.calls());
        assertEquals(List.of(), calls);
        assertNothingWritten();
    }

    /** NS-2 (unit part): a version past its 7 days, or another version number, answers 409 without an entry. */
    @Test
    void recordNotSigned_notAwaiting_noEntry() {
        storeSent(A1, "U1", LEAD_1, OWNER, clock().minus(8, ChronoUnit.DAYS));
        storeSent(A2, "U2", LEAD_1, OWNER, clock().minus(1, ChronoUnit.HOURS));

        for (AgreementNotSignedCommand command : List.of(new AgreementNotSignedCommand(A1, 0L, 1, null),
                new AgreementNotSignedCommand(A2, 0L, 2, null))) {
            AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                    () -> service().recordNotSigned(command, VIEWER), command.toString());

            assertEquals(Reason.AGREEMENT_NOT_AWAITING_PAPER_RECORD, refused.reason());
            assertEquals(List.of(), refused.entries());
        }
        assertNothingWritten();
    }

    /** NS-2 (unit part): the data version the Sale read is out of date; 409 with the entry expectedDataVersion. */
    @Test
    void recordNotSigned_stale_expectedDataVersionEntry() {
        storeSent(A1, "U1", LEAD_1, OWNER, clock().minus(1, ChronoUnit.HOURS));

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service().recordNotSigned(new AgreementNotSignedCommand(A1, 4L, 1, null), VIEWER));

        assertEquals(Reason.CONCURRENT_MODIFICATION, refused.reason());
        assertEquals(List.of(new Entry("expectedDataVersion", null)), refused.entries());
        assertNothingWritten();
    }

    /** S11-P14 (unit part): a malformed id, an unknown id and a lead the actor may not see answer 404 alike. */
    @Test
    void recordNotSigned_unknownOrInvisible_notFound() {
        storeSent(A3, "U3", HIDDEN_LEAD, OWNER, clock().minus(1, ChronoUnit.HOURS));

        assertThrows(BrokerageNotFoundException.class, () -> service()
                .recordNotSigned(new AgreementNotSignedCommand("not-an-id", 0L, 1, null), VIEWER));
        assertEquals(List.of(), agreements.calls());
        assertThrows(BrokerageNotFoundException.class, () -> service()
                .recordNotSigned(new AgreementNotSignedCommand(UNKNOWN, 0L, 1, null), VIEWER));
        assertThrows(BrokerageNotFoundException.class, () -> service()
                .recordNotSigned(new AgreementNotSignedCommand(A3, 0L, 1, null), VIEWER));

        assertEquals(List.of("findById " + UNKNOWN, "findById " + A3, "forUpdate " + HIDDEN_LEAD + " " + SALE), calls);
        assertNothingWritten();
    }

    /** S11-P14 (unit part): a manager, and another Sale who may see the lead, are not its assignee; 403, no entry. */
    @Test
    void recordNotSigned_notAssignee_assigneeOnly() {
        storeSent(A1, "U1", LEAD_1, OWNER, clock().minus(1, ChronoUnit.HOURS));

        for (StaffViewer viewer : List.of(new StaffViewer(MANAGER, Set.of("ROLE_SALES_MANAGER")),
                new StaffViewer(OTHER_SALE, Set.of("ROLE_SALE")))) {
            AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                    () -> service().recordNotSigned(new AgreementNotSignedCommand(A1, 0L, 1, null), viewer),
                    viewer.toString());

            assertEquals(Reason.AGREEMENT_ASSIGNEE_ONLY, refused.reason());
            assertEquals(List.of(), refused.entries());
        }
        assertNothingWritten();
    }

    // ==================== the activation by basis (S11-D6) ====================

    /**
     * AV-1 (unit part): on the paper basis a call time activates the version: the decision holds the paper statement and
     * the call time truncated to micros, no document; the record stays; the outbox events as E05-S6; no notice.
     */
    @Test
    void activate_paperBasisWithCallTime_activatedOnPaper() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        Instant recordedAt = clock().minus(1, ChronoUnit.HOURS);
        storeRecorded(SALE, recordedAt, new AgreementPeriod(today, today.plusMonths(6)));
        Instant calledAt = clock().minus(10, ChronoUnit.MINUTES).plusNanos(789);

        service().activate(paperActivation(PaperActivationStatement.VERSION, calledAt), MANAGER_VIEWER);

        Instant now = trail.events().getFirst().at();
        assertEquals(List.of(new Event(A1, 1, AgreementEventType.ACTIVATED, MANAGER, now)), trail.events());
        BrokerageAgreement stored = read(A1);
        assertEquals(AgreementStatus.ACTIVE, stored.getStatus());
        assertEquals(1L, stored.getRowVersionOrNull());
        AgreementVersion version = stored.getVersions().getFirst();
        assertEquals(VersionStatus.EFFECTIVE, version.getStatus());
        assertEquals(ActivationDecision.activatedOnPaper(MANAGER, now, PaperActivationStatement.VERSION,
                calledAt.truncatedTo(ChronoUnit.MICROS)), version.getActivationOrNull());
        assertNull(version.getActivationOrNull().signedDocumentOrNull());
        assertEquals(PaperRecord.signed(SALE, recordedAt, RecordingStatement.VERSION, DOCUMENT),
                version.getPaperRecordOrNull());
        assertEquals(List.of(UnitAdvertisingChangedEvent.now(UNIT), UnitAdvertisingChangedEvent.dueAt(UNIT,
                version.endsAt())), outbox.events());
        assertEquals(List.of(), trail.accesses());
    }

    /**
     * FN-9 (brokerage-agreement BR-11, E-16; E05-S9b spec S9b-D11): on the paper basis too, a version with an old
     * English fee name is not activated: 409 AGREEMENT_FEE_NAME_NOT_ALLOWED with its position, nothing written.
     */
    @Test
    void activate_paperBasisEnglishFeeName_feeNameNotAllowed() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        Instant recordedAt = clock().minus(1, ChronoUnit.HOURS);
        Instant sentAt = recordedAt.minus(1, ChronoUnit.HOURS);
        VersionTerms terms = new VersionTerms(8_000_000L, new TermsDeposit(DepositBasis.MONTHS, 2, null), 12, 1,
                List.of(new MandatoryFee("Điện", FeeBasis.AMOUNT, 3_500L, ChargeUnit.PER_KWH),
                        new MandatoryFee("Water", FeeBasis.PROVIDER_TARIFF, null, null)));
        agreements.store(BrokerageAgreement.load(A1, UNIT, "P104", "P1", TransactionType.LONG_TERM_RENT, OWNER, LEAD_1,
                AgreementStatus.AWAITING_CONFIRMATION, "S9", sentAt, recordedAt, 0L, List.of(AgreementVersion.load(
                        "V" + A1, 1, VersionStatus.OWNER_CONFIRMED, new AgreementPeriod(today, today.plusMonths(6)),
                        LEAD_1, "I1", "S9", sentAt, recordedAt, CONSENT, terms, FEE, sentAt, null, null,
                        PaperRecord.signed(SALE, recordedAt, RecordingStatement.VERSION, DOCUMENT)))));

        AgreementRefusedException refused = activationRefused(paperActivation(PaperActivationStatement.VERSION,
                clock().minus(10, ChronoUnit.MINUTES)));

        assertEquals(Reason.AGREEMENT_FEE_NAME_NOT_ALLOWED, refused.reason());
        assertEquals(List.of(new Entry("terms.mandatoryFees[1].name", null)), refused.entries());
        assertNothingWritten();
    }

    /**
     * AV-4 (unit part), open state: valid document values without a call time pass the body's step, then answer 400 on
     * ownerCalledAt on the paper basis, after the reads.
     */
    @Test
    void activate_paperBasisWithoutCallTime_calledAtEntry() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeRecorded(SALE, clock().minus(1, ChronoUnit.HOURS), new AgreementPeriod(today, today.plusMonths(6)));

        AgreementRefusedException refused = activationRefused(documentActivation(ActivationStatement.VERSION, today));

        assertEquals(Reason.VALIDATION_FAILED, refused.reason());
        assertEquals(List.of(new Entry("ownerCalledAt", null)), refused.entries());
        assertEquals(List.of("findById " + A1, "forUpdate " + LEAD_1 + " " + MANAGER), calls.stream()
                .filter(call -> call.startsWith("findById") || call.startsWith("forUpdate")).toList());
        assertNothingWritten();
    }

    /**
     * AV-4 (unit part), open state, spec 4.3's change on purpose: a body with neither a call time nor a document value
     * answers the single entry documentNumber, before any read and whatever the version's basis.
     */
    @Test
    void activate_noCallTimeNoDocument_documentNumberEntryNoRead() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeRecorded(SALE, clock().minus(1, ChronoUnit.HOURS), new AgreementPeriod(today, today.plusMonths(6)));

        AgreementContentException refused = assertThrows(AgreementContentException.class, () -> service().activate(
                new AgreementActivateCommand(A1, 0L, 1, PaperActivationStatement.VERSION, null, null, null, null, null),
                MANAGER_VIEWER));

        assertEquals("documentNumber", refused.field());
        assertEquals(List.of(), agreements.calls());
        assertEquals(List.of(), calls);
        assertNothingWritten();
    }

    /**
     * AV-4 (unit part), plan S11-P5: with a call time, each document value sent beside it answers 400, one entry per
     * field in the order documentNumber, signedOn, sunvibeSignatoryName, sunvibeSignatoryTitle, before any read.
     */
    @Test
    void activate_documentFieldsBesideCallTime_entryPerField() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeRecorded(SALE, clock().minus(1, ChronoUnit.HOURS), new AgreementPeriod(today, today.plusMonths(6)));
        Instant calledAt = clock().minus(10, ChronoUnit.MINUTES);

        AgreementRefusedException all = activationRefused(new AgreementActivateCommand(A1, 0L, 1,
                PaperActivationStatement.VERSION, DOCUMENT_NUMBER, today, "Nguyen Van A", "Director", calledAt));
        AgreementRefusedException two = activationRefused(new AgreementActivateCommand(A1, 0L, 1,
                PaperActivationStatement.VERSION, null, today, null, "  ", calledAt));

        assertEquals(Reason.VALIDATION_FAILED, all.reason());
        assertEquals(List.of(new Entry("documentNumber", null), new Entry("signedOn", null),
                new Entry("sunvibeSignatoryName", null), new Entry("sunvibeSignatoryTitle", null)), all.entries());
        assertEquals(List.of(new Entry("signedOn", null), new Entry("sunvibeSignatoryTitle", null)), two.entries());
        assertEquals(List.of(), agreements.calls());
        assertEquals(List.of(), calls);
        assertNothingWritten();
    }

    /** AV-4 (unit part): a call time after the server's now answers 400 on ownerCalledAt before any read. */
    @Test
    void activate_callTimeAfterNow_calledAtEntryNoRead() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeRecorded(SALE, clock().minus(1, ChronoUnit.HOURS), new AgreementPeriod(today, today.plusMonths(6)));

        AgreementRefusedException refused = activationRefused(paperActivation(PaperActivationStatement.VERSION,
                clock().plus(5, ChronoUnit.MINUTES)));

        assertEquals(Reason.VALIDATION_FAILED, refused.reason());
        assertEquals(List.of(new Entry("ownerCalledAt", null)), refused.entries());
        assertEquals(List.of(), agreements.calls());
        assertEquals(List.of(), calls);
        assertNothingWritten();
    }

    /** AV-4 (unit part): a call before the minute of the record answers 400 on ownerCalledAt, after the reads. */
    @Test
    void activate_callTimeBeforeRecordMinute_calledAtEntry() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        Instant recordedAt = clock().minus(1, ChronoUnit.HOURS);
        storeRecorded(SALE, recordedAt, new AgreementPeriod(today, today.plusMonths(6)));

        AgreementRefusedException refused = activationRefused(paperActivation(PaperActivationStatement.VERSION,
                recordedAt.truncatedTo(ChronoUnit.MINUTES).minusNanos(1)));

        assertEquals(Reason.VALIDATION_FAILED, refused.reason());
        assertEquals(List.of(new Entry("ownerCalledAt", null)), refused.entries());
        assertEquals(1, calls.stream().filter(call -> call.startsWith("forUpdate")).count());
        assertNothingWritten();
    }

    /**
     * Review Focus, date edges: a call at the record's minute itself is accepted; a call time near Instant.MAX answers
     * 400 on ownerCalledAt, never an exception of the time arithmetic (SV-033).
     */
    @Test
    void activate_callTimeEdges_minuteAcceptedFarFutureRefused() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        Instant recordedAt = clock().minus(1, ChronoUnit.HOURS);
        storeRecorded(SALE, recordedAt, new AgreementPeriod(today, today.plusMonths(6)));

        AgreementRefusedException far = activationRefused(paperActivation(PaperActivationStatement.VERSION,
                Instant.MAX.minusSeconds(1)));
        assertEquals(List.of(new Entry("ownerCalledAt", null)), far.entries());
        assertNothingWritten();

        Instant minute = recordedAt.truncatedTo(ChronoUnit.MINUTES);
        service().activate(paperActivation(PaperActivationStatement.VERSION, minute), MANAGER_VIEWER);

        assertEquals(minute, read(A1).getVersions().getFirst().getActivationOrNull().ownerCalledAtOrNull());
    }

    /**
     * AV-4 (unit part), E-19: a call time on a version the owner confirmed online (the old path) answers 409
     * AGREEMENT_PAPER_RECORD_REQUIRED, where online answers stay open and where they are switched off.
     */
    @Test
    void activate_oldPathWithCallTime_paperRecordRequired() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeConfirmedOnline(clock().minus(1, ChronoUnit.HOURS), new AgreementPeriod(today, today.plusMonths(6)));

        for (FixedAgreementSwitches state : List.of(new FixedAgreementSwitches(),
                FixedAgreementSwitches.onlineAnswersOff())) {
            switches = state;
            AgreementRefusedException refused = activationRefused(paperActivation(PaperActivationStatement.VERSION,
                    clock().minus(10, ChronoUnit.MINUTES)));

            assertEquals(Reason.AGREEMENT_PAPER_RECORD_REQUIRED, refused.reason(),
                    "online answers on: " + state.ownerOnlineAnswersEnabled());
            assertEquals(List.of(), refused.entries());
        }
        assertNothingWritten();
    }

    /** AV-4 (unit part): each basis takes its own statement; the other basis's statement answers 409, nothing written. */
    @Test
    void activate_statementOfOtherBasis_outdated() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeRecorded(SALE, clock().minus(1, ChronoUnit.HOURS), new AgreementPeriod(today, today.plusMonths(6)));

        AgreementRefusedException paper = activationRefused(paperActivation(ActivationStatement.VERSION,
                clock().minus(10, ChronoUnit.MINUTES)));
        storeConfirmedOnline(clock().minus(1, ChronoUnit.HOURS), new AgreementPeriod(today, today.plusMonths(6)));
        AgreementRefusedException online = activationRefused(documentActivation(PaperActivationStatement.VERSION,
                today));

        assertEquals(Reason.AGREEMENT_STATEMENT_OUTDATED, paper.reason());
        assertEquals(Reason.AGREEMENT_STATEMENT_OUTDATED, online.reason());
        assertNothingWritten();
    }

    /**
     * AV-2 (unit part): the Sale leader who recorded the paper, no longer the lead's assignee since a reassignment, is
     * not independent of the version: 403 AGREEMENT_ACTIVATOR_NOT_INDEPENDENT, nothing written.
     */
    @Test
    void activate_recorder_notIndependent() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        leads.lead(LEAD_1, SALE, SALE, RECORDER, MANAGER);
        storeRecorded(RECORDER, clock().minus(1, ChronoUnit.HOURS), new AgreementPeriod(today, today.plusMonths(6)));

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class, () -> service().activate(
                paperActivation(PaperActivationStatement.VERSION, clock().minus(10, ChronoUnit.MINUTES)),
                new StaffViewer(RECORDER, Set.of("ROLE_SALE_LEADER", "ROLE_SALE"))));

        assertEquals(Reason.AGREEMENT_ACTIVATOR_NOT_INDEPENDENT, refused.reason());
        assertEquals(List.of(), refused.entries());
        assertNothingWritten();
    }

    /** S11-P14 (unit part): the same recorder refusing the activation is refused alike, nothing written. */
    @Test
    void refuseActivation_recorder_notIndependent() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        leads.lead(LEAD_1, SALE, SALE, RECORDER, MANAGER);
        storeRecorded(RECORDER, clock().minus(1, ChronoUnit.HOURS), new AgreementPeriod(today, today.plusMonths(6)));

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class, () -> service()
                .refuseActivation(new AgreementRefuseActivationCommand(A1, 0L, 1, ActivationRefusalType.RECORD_WRONG,
                        null), new StaffViewer(RECORDER, Set.of("ROLE_SALE_LEADER", "ROLE_SALE"))));

        assertEquals(Reason.AGREEMENT_ACTIVATOR_NOT_INDEPENDENT, refused.reason());
        assertNothingWritten();
    }

    /**
     * AV-6 (unit part), S11-D7: a version on either basis is refused with one of the new types: ACTIVATION_REFUSED with
     * the refusal, its basis kept, the agreement drafting again, one row; no event.
     */
    @Test
    void refuseActivation_oldPathAndPaper_refused() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        Instant recordedAt = clock().minus(1, ChronoUnit.HOURS);
        storeRecorded(SALE, recordedAt, new AgreementPeriod(today, today.plusMonths(6)));

        service().refuseActivation(new AgreementRefuseActivationCommand(A1, 0L, 1, ActivationRefusalType.RECORD_WRONG,
                " The number differs. "), MANAGER_VIEWER);

        Instant paperAt = trail.events().getFirst().at();
        AgreementVersion paper = read(A1).getVersions().getFirst();
        assertEquals(AgreementStatus.DRAFTING, read(A1).getStatus());
        assertEquals(VersionStatus.ACTIVATION_REFUSED, paper.getStatus());
        assertEquals(ActivationDecision.refused(MANAGER, paperAt, ActivationRefusalType.RECORD_WRONG,
                "The number differs."), paper.getActivationOrNull());
        assertEquals(recordedAt, paper.getPaperRecordOrNull().recordedAt());

        Instant confirmedAt = clock().minus(1, ChronoUnit.HOURS);
        storeConfirmedOnline(confirmedAt, new AgreementPeriod(today, today.plusMonths(6)));
        service().refuseActivation(new AgreementRefuseActivationCommand(A1, 0L, 1, ActivationRefusalType.OWNER_DENIED,
                null), MANAGER_VIEWER);

        Instant onlineAt = trail.events().get(1).at();
        AgreementVersion online = read(A1).getVersions().getFirst();
        assertEquals(VersionStatus.ACTIVATION_REFUSED, online.getStatus());
        assertEquals(ActivationDecision.refused(MANAGER, onlineAt, ActivationRefusalType.OWNER_DENIED, null),
                online.getActivationOrNull());
        assertEquals(confirmedAt, online.getOwnerAnswerOrNull().answeredAt());
        assertEquals(List.of(new Event(A1, 1, AgreementEventType.ACTIVATION_REFUSED, MANAGER, paperAt),
                new Event(A1, 1, AgreementEventType.ACTIVATION_REFUSED, MANAGER, onlineAt)), trail.events());
        assertEquals(List.of(), outbox.events());
    }

    // ==================== fixtures ====================

    private AgreementRefusedException activationRefused(AgreementActivateCommand command) {
        return assertThrows(AgreementRefusedException.class, () -> service().activate(command, MANAGER_VIEWER));
    }

    /** The paper body of {@link #A1}'s version 1: the statement and the call time, no document value. */
    private static AgreementActivateCommand paperActivation(String statementVersion, Instant ownerCalledAt) {
        return new AgreementActivateCommand(A1, 0L, 1, statementVersion, null, null, null, null, ownerCalledAt);
    }

    /** The old body of {@link #A1}'s version 1: the statement and the four document values, no call time. */
    private static AgreementActivateCommand documentActivation(String statementVersion, LocalDate signedOn) {
        return new AgreementActivateCommand(A1, 0L, 1, statementVersion, DOCUMENT_NUMBER, signedOn, "Nguyen Van A",
                "Director", null);
    }

    /**
     * Stores {@link #A1} on {@link #UNIT} and lead L1, AWAITING_CONFIRMATION, its version 1 OWNER_CONFIRMED by the paper
     * that recorder recorded at {@code recordedAt} (locked an hour before), row version 0.
     */
    private void storeRecorded(String recorder, Instant recordedAt, AgreementPeriod period) {
        Instant sentAt = recordedAt.minus(1, ChronoUnit.HOURS);
        agreements.store(BrokerageAgreement.load(A1, UNIT, "P104", "P1", TransactionType.LONG_TERM_RENT, OWNER, LEAD_1,
                AgreementStatus.AWAITING_CONFIRMATION, "S9", sentAt, recordedAt, 0L, List.of(AgreementVersion.load(
                        "V" + A1, 1, VersionStatus.OWNER_CONFIRMED, period, LEAD_1, "I1", "S9", sentAt, recordedAt,
                        CONSENT, TERMS, FEE, sentAt, null, null,
                        PaperRecord.signed(recorder, recordedAt, RecordingStatement.VERSION, DOCUMENT)))));
    }

    /**
     * Stores {@link #A1} on {@link #UNIT} and lead L1, AWAITING_CONFIRMATION, its version 1 confirmed online by its owner
     * at {@code confirmedAt} (the old path), row version 0.
     */
    private void storeConfirmedOnline(Instant confirmedAt, AgreementPeriod period) {
        Instant sentAt = confirmedAt.minus(1, ChronoUnit.HOURS);
        agreements.store(BrokerageAgreement.load(A1, UNIT, "P104", "P1", TransactionType.LONG_TERM_RENT, OWNER, LEAD_1,
                AgreementStatus.AWAITING_CONFIRMATION, "S9", sentAt, confirmedAt, 0L, List.of(AgreementVersion.load(
                        "V" + A1, 1, VersionStatus.OWNER_CONFIRMED, period, LEAD_1, "I1", "S9", sentAt, confirmedAt,
                        CONSENT, TERMS, FEE, sentAt,
                        OwnerAnswer.confirmed(OWNER, AgreementStatement.VERSION, confirmedAt)))));
    }

    private AgreementRefusedException recordRefused(AgreementPaperRecordCommand command, StaffViewer viewer) {
        return assertThrows(AgreementRefusedException.class, () -> service().recordPaper(command, viewer));
    }

    /** A refusal writes nothing: no update, no history row, no event. */
    private void assertNothingWritten() {
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
        assertEquals(List.of(), outbox.events());
    }

    /** The document of {@link #DOCUMENT}, entered with spaces around some values. */
    private static AgreementPaperRecordCommand record(String statementVersion, LocalDate signedOn,
                                                      AgreementPaperItemInput... items) {
        return new AgreementPaperRecordCommand(statementVersion, PaperDocumentType.CONTRACT, " HD-2026/031 ", signedOn,
                " Tran Thi B", "Nguyen Van A ", "  Director", List.of(items));
    }

    private static AgreementPaperItemInput item(String agreementId, long expectedDataVersion) {
        return new AgreementPaperItemInput(agreementId, 1, expectedDataVersion);
    }

    /** A usable basis mapping U1 to U3 with no reason, declaring that owner. */
    private static IntakeBasisFacts basis(String declaredOwner, List<Holding> holdings) {
        return new IntakeBasisFacts("I1", "P1", "USABLE", List.of(new Unit("U1", "P101", List.of()),
                new Unit("U2", "P102", List.of()), new Unit("U3", "P103", List.of()), new Unit(UNIT, "P104", List.of())),
                new OwnerIdentityFacts("USER", declaredOwner), holdings);
    }

    /**
     * Stores an agreement of that owner on the unit and lead, AWAITING_CONFIRMATION, its version 1 complete,
     * AWAITING_OWNER and locked for signing at {@code sentAt}, row version 0.
     */
    private void storeSent(String agreementId, String unitId, String leadId, String ownerUserId, Instant sentAt) {
        Instant created = sentAt.minus(1, ChronoUnit.HOURS);
        agreements.store(BrokerageAgreement.load(agreementId, unitId, "P101", "P1", TransactionType.LONG_TERM_RENT,
                ownerUserId, leadId, AgreementStatus.AWAITING_CONFIRMATION, "S9", created, sentAt, 0L,
                List.of(AgreementVersion.load("V" + agreementId, 1, VersionStatus.AWAITING_OWNER,
                        new AgreementPeriod(START, START.plusMonths(6)), leadId, "I1", "S9", created, sentAt, CONSENT,
                        TERMS, FEE, sentAt))));
    }

    /** As {@link #storeSent}, with a landlord record of that id as the landlord. */
    private void storeSentOfRecord(String agreementId, String unitId, String leadId, String partyId, Instant sentAt) {
        Instant created = sentAt.minus(1, ChronoUnit.HOURS);
        agreements.store(BrokerageAgreement.load(agreementId, unitId, "P101", "P1", TransactionType.LONG_TERM_RENT,
                OwnerRef.party(partyId), leadId, AgreementStatus.AWAITING_CONFIRMATION, "S9", created, sentAt, 0L,
                List.of(AgreementVersion.load("V" + agreementId, 1, VersionStatus.AWAITING_OWNER,
                        new AgreementPeriod(START, START.plusMonths(6)), leadId, "I1", "S9", created, sentAt, CONSENT,
                        TERMS, FEE, sentAt)), null, null, PhotoConsentWithdrawals.NONE));
    }

    /** Stores an agreement DRAFTING on the unit and lead, its version 1 a DRAFT never locked, row version 0. */
    private void storeDraft(String agreementId, String unitId, String leadId, String ownerUserId) {
        Instant created = clock().minus(1, ChronoUnit.DAYS);
        agreements.store(BrokerageAgreement.load(agreementId, unitId, "P101", "P1", TransactionType.LONG_TERM_RENT,
                ownerUserId, leadId, AgreementStatus.DRAFTING, "S9", created, created, 0L,
                List.of(AgreementVersion.load("V" + agreementId, 1, VersionStatus.DRAFT,
                        new AgreementPeriod(START, START.plusMonths(6)), leadId, "I1", "S9", created, created, CONSENT,
                        TERMS, FEE, null))));
    }

    /** The stored agreement, read without a repository call. */
    private BrokerageAgreement read(String agreementId) {
        return agreements.all().stream().filter(agreement -> agreement.getId().equals(agreementId)).findFirst()
                .orElseThrow();
    }

    /** The service's clock, as it reads it. */
    private static Instant clock() {
        return AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
    }

    /**
     * Plan S11-P13: every call goes to the wrapped {@link InMemoryAgreementRepository}; {@code findById} and
     * {@code update} also add {@code "findById <id>"} and {@code "update <id>"} to the list the lead port shares, so one
     * list shows the reads, the lead locks and the updates in their order.
     */
    private static final class IdLoggingAgreementRepository implements AgreementDomainRepository {

        private final InMemoryAgreementRepository delegate;
        private final List<String> calls;

        IdLoggingAgreementRepository(InMemoryAgreementRepository delegate, List<String> calls) {
            this.delegate = delegate;
            this.calls = calls;
        }

        @Override
        public void create(BrokerageAgreement agreement) {
            delegate.create(agreement);
        }

        @Override
        public Optional<BrokerageAgreement> findById(String id) {
            calls.add("findById " + id);
            return delegate.findById(id);
        }

        @Override
        public void update(BrokerageAgreement agreement) {
            calls.add("update " + agreement.getId());
            delegate.update(agreement);
        }

        @Override
        public List<UnfinishedAgreement> unfinishedOf(Collection<String> unitIds, TransactionType type) {
            return delegate.unfinishedOf(unitIds, type);
        }

        @Override
        public List<BrokerageAgreement> sentToOwner(String ownerUserId, int limit) {
            return delegate.sentToOwner(ownerUserId, limit);
        }

        @Override
        public List<String> dueLapseAgreementIds(Instant sentAtOrBefore, int limit) {
            return delegate.dueLapseAgreementIds(sentAtOrBefore, limit);
        }

        @Override
        public List<BrokerageAgreement> findAllById(Collection<String> ids) {
            return delegate.findAllById(ids);
        }

        @Override
        public boolean lockForShare(String agreementId) {
            return delegate.lockForShare(agreementId);
        }

        @Override
        public List<String> dueActivationLapseAgreementIds(Instant answeredAtOrBefore, int limit) {
            return delegate.dueActivationLapseAgreementIds(answeredAtOrBefore, limit);
        }

        @Override
        public List<String> duePaperActivationLapseAgreementIds(Instant cutoff, int limit) {
            return delegate.duePaperActivationLapseAgreementIds(cutoff, limit);
        }

        @Override
        public List<String> dueStartAgreementIds(LocalDate startOnOrBefore, int limit) {
            return delegate.dueStartAgreementIds(startOnOrBefore, limit);
        }

        @Override
        public Optional<BrokerageAgreement> findByIdForUpdate(String id) {
            return delegate.findByIdForUpdate(id);
        }

        @Override
        public List<String> dueExpiryAgreementIds(LocalDate endBefore, int limit) {
            return delegate.dueExpiryAgreementIds(endBefore, limit);
        }
    }
}
