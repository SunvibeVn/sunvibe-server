package vn.sunvibe.brokerage.core.application.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.function.Executable;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.brokerage.core.application.command.AgreementActivateCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementConfirmCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementCreateCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementDraftCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementOpenDraftCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementRefuseActivationCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementRejectCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementSendCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementVersionInput;
import vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException;
import vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException.Entry;
import vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException.Reason;
import vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException;
import vn.sunvibe.brokerage.core.application.shared.external.account.PasswordCheck;
import vn.sunvibe.brokerage.core.application.shared.external.property.IntakeBasisFacts;
import vn.sunvibe.brokerage.core.application.shared.external.property.IntakeBasisFacts.Holding;
import vn.sunvibe.brokerage.core.application.shared.external.property.IntakeBasisFacts.Unit;
import vn.sunvibe.brokerage.core.application.shared.external.property.OwnerIdentityFacts;
import vn.sunvibe.brokerage.core.application.usecase.AgreementCreateResult;
import vn.sunvibe.brokerage.core.application.usecase.StaffViewer;
import vn.sunvibe.brokerage.core.domain.exception.AgreementContentException;
import vn.sunvibe.brokerage.core.domain.exception.AgreementPeriodException;
import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationDecision;
import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationRefusalType;
import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationStatement;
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
import vn.sunvibe.brokerage.core.domain.model.agreement.SignedDocument;
import vn.sunvibe.brokerage.core.domain.model.agreement.TermsDeposit;
import vn.sunvibe.brokerage.core.domain.model.agreement.TransactionType;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionTerms;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementEventType;
import vn.sunvibe.brokerage.core.domain.model.owner.OwnerRef;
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
import vn.sunvibe.brokerage.core.testsupport.RecordingEventOutboxPort;
import vn.sunvibe.brokerage.core.testsupport.RecordingOwnerAccountPort;
import vn.sunvibe.shared.outbox.UnitAdvertisingChangedEvent;
import vn.sunvibe.shared.time.AppClock;
import vn.sunvibe.shared.transaction.CommandTransaction;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Creating a draft agreement (brokerage-agreement US-1 AC-1 to AC-4; BR-1 to BR-6, BR-16, BR-18; E05-S2 spec 3.1,
 * S2-D2, S2-D5, S2-D6, S2-D7): the steps run in the spec's order and the first failing one answers.
 */
class AgreementCommandServiceTest {

    private static final String LEAD = "L1";
    private static final String SALE = "S";
    private static final String OWNER = "O";
    private static final StaffViewer VIEWER = new StaffViewer(SALE, Set.of("ROLE_SALE"));
    private static final LocalDate START = LocalDate.parse("2027-01-01");
    private static final LocalDate END = LocalDate.parse("2027-12-31");
    private static final OwnerIdentityFacts LANDLORD = new OwnerIdentityFacts("USER", OWNER);
    private static final List<Holding> HOLDINGS = List.of(new Holding(LANDLORD, "OWNER", "UNVERIFIED"));
    private static final IntakeBasisFacts BASIS = basis("USABLE",
            new Unit("U1", "P101", List.of()), new Unit("U2", "P102", List.of("UNIT_STOP")));
    private static final String AGREEMENT = "01JAGRE0000000000000000001";
    private static final PhotoConsent CONSENT = new PhotoConsent(true, false);
    private static final VersionTerms TERMS = new VersionTerms(8_000_000L,
            new TermsDeposit(DepositBasis.MONTHS, 2, null), 12, 1,
            List.of(new MandatoryFee("Điện", FeeBasis.AMOUNT, 3_500L, ChargeUnit.PER_KWH),
                    new MandatoryFee("Nước", FeeBasis.PROVIDER_TARIFF, null, null)));

    private final List<String> calls = new ArrayList<>();
    private final InMemoryBasisLeadPort leads = new InMemoryBasisLeadPort(calls).lead(LEAD, SALE, SALE, "M", "S2");
    private final InMemoryIntakeBasisPort bases = new InMemoryIntakeBasisPort(calls).basis(LEAD, BASIS);
    private final RecordingOwnerAccountPort accounts = new RecordingOwnerAccountPort(calls).answer(OWNER, true);
    private final InMemoryAgreementRepository agreements = new InMemoryAgreementRepository();
    private final RecordingAgreementTrail trail = new RecordingAgreementTrail();
    private final Iterator<String> ids = List.of("A1", "V1", "A2", "V2", "A3", "V3").iterator();
    private final RecordingAccountPasswordPort passwords = new RecordingAccountPasswordPort();
    private final RecordingEventOutboxPort outbox = new RecordingEventOutboxPort();
    private FixedAgreementSwitches switches = new FixedAgreementSwitches();

    private final NoLockWaits lockWaits = new NoLockWaits();

    private AgreementCommandService service() {
        return new AgreementCommandService(leads, bases, accounts, agreements, trail, ids::next, switches,
                passwords, new TransactionTemplate(new NoDatabaseTransactions()), outbox,
                new InMemoryAgreementSuspensionRepository(),
                NoLockWaits.transaction(), lockWaits, new InMemoryPhotoConsentWithdrawalRepository());
    }

    @Test
    void create_assignedSaleEligibleUnit_writesAgreementVersionAndOneEvent() {
        AgreementCreateResult result = service().create(command("U1"), VIEWER);

        assertEquals(new AgreementCreateResult("A1"), result);
        BrokerageAgreement stored = agreements.all().get(0);
        assertEquals("A1", stored.getId());
        assertEquals(AgreementStatus.DRAFTING, stored.getStatus());
        assertEquals("U1", stored.getUnitId());
        assertEquals("P101", stored.getUnitCodeOrNull());
        assertEquals("P1", stored.getPropertyId());
        assertEquals(TransactionType.LONG_TERM_RENT, stored.getTransactionType());
        assertEquals(OWNER, stored.getOwnerUserIdOrNull());
        assertEquals(LEAD, stored.getBasisLeadId());
        assertEquals(SALE, stored.getCreatedByUserId());
        assertNull(stored.getRowVersionOrNull());
        AgreementVersion version = stored.getVersions().get(0);
        assertEquals(1, stored.getVersions().size());
        assertEquals("V1", version.getId());
        assertEquals(1, version.getVersionNo());
        assertEquals(VersionStatus.DRAFT, version.getStatus());
        assertEquals(new AgreementPeriod(START, END), version.getPeriod());
        assertEquals(LEAD, version.getBasisLeadId());
        assertEquals("I1", version.getBasisIntakeId());
        assertEquals(SALE, version.getCreatedByUserId());
        assertEquals(1, trail.events().size());
        RecordingAgreementTrail.Event event = trail.events().get(0);
        assertEquals(new RecordingAgreementTrail.Event("A1", 1, AgreementEventType.CREATED, SALE, event.at()), event);
        Instant at = event.at();
        assertEquals(at, stored.getCreatedAt());
        assertEquals(at, stored.getUpdatedAt());
        assertEquals(at, version.getCreatedAt());
        assertEquals(at, version.getUpdatedAt());
        assertEquals(0, at.getNano() % 1_000);
        assertEquals(List.of(), trail.accesses());
    }

    @Test
    void create_steps_lockedLeadThenBasisThenOwnerThenLookup() {
        service().create(command("U1"), VIEWER);

        assertEquals(List.of("forUpdate " + LEAD + " " + SALE, "basis " + LEAD, "account " + OWNER), calls);
        assertEquals(List.of("unfinishedOf", "create"), agreements.calls());
    }

    @Test
    void create_periodOrTypeRefused_beforeAnyRead() {
        AgreementPeriodException period = assertThrows(AgreementPeriodException.class, () -> service().create(
                new AgreementCreateCommand(LEAD, "U1", "LONG_TERM_RENT", START, LocalDate.parse("2028-01-02")), VIEWER));
        assertEquals("endDate", period.field());

        AgreementRefusedException type = assertThrows(AgreementRefusedException.class, () -> service().create(
                new AgreementCreateCommand(LEAD, "U1", "SALE", START, END), VIEWER));
        assertEquals(Reason.VALIDATION_FAILED, type.reason());
        assertEquals(List.of(new Entry("transactionType", List.of("LONG_TERM_RENT"))), type.entries());

        AgreementRefusedException both = assertThrows(AgreementRefusedException.class, () -> service().create(
                new AgreementCreateCommand(LEAD, "U1", "SALE", START, LocalDate.parse("2028-01-02")), VIEWER));
        assertEquals(List.of(new Entry("transactionType", List.of("LONG_TERM_RENT"))), both.entries());

        assertEquals(List.of(), calls);
        assertEquals(List.of(), agreements.calls());
        assertEquals(List.of(), trail.events());
    }

    @Test
    void create_leadNotVisible_notFound() {
        InMemoryBasisLeadPort hidden = new InMemoryBasisLeadPort(calls).lead(LEAD, SALE, "M");
        AgreementCommandService service = new AgreementCommandService(hidden, bases, accounts, agreements, trail,
                ids::next, switches, passwords, new TransactionTemplate(new NoDatabaseTransactions()),
                new RecordingEventOutboxPort(), new InMemoryAgreementSuspensionRepository(),
                NoLockWaits.transaction(), new NoLockWaits(), new InMemoryPhotoConsentWithdrawalRepository());

        assertThrows(BrokerageNotFoundException.class, () -> service.create(command("U1"), VIEWER));

        assertEquals(List.of("forUpdate " + LEAD + " " + SALE), calls);
        assertEquals(List.of(), agreements.all());
    }

    @Test
    void create_notAssignee_refused() {
        for (StaffViewer viewer : List.of(new StaffViewer("M", Set.of("ROLE_SALES_MANAGER")),
                new StaffViewer("S2", Set.of("ROLE_ADMIN", "ROLE_SUPER_ADMIN")),
                new StaffViewer(SALE, Set.of("ROLE_SALES_MANAGER")))) {
            AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                    () -> service().create(command("U1"), viewer), viewer.toString());

            assertEquals(Reason.AGREEMENT_NOT_ASSIGNEE, refused.reason());
            assertEquals(List.of(), refused.entries());
        }
        assertEquals(0, calls.stream().filter(call -> call.startsWith("basis")).count());
        assertEquals(List.of(), agreements.all());
        assertEquals(List.of(), trail.events());
    }

    @Test
    void create_noBasis_notEligibleBasisOnly() {
        InMemoryIntakeBasisPort none = new InMemoryIntakeBasisPort(calls);
        AgreementCommandService service = new AgreementCommandService(leads, none, accounts, agreements, trail,
                ids::next, switches, passwords, new TransactionTemplate(new NoDatabaseTransactions()),
                new RecordingEventOutboxPort(), new InMemoryAgreementSuspensionRepository(),
                NoLockWaits.transaction(), new NoLockWaits(), new InMemoryPhotoConsentWithdrawalRepository());

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service.create(command("U1"), VIEWER));

        assertEquals(Reason.AGREEMENT_NOT_ELIGIBLE, refused.reason());
        assertEquals(List.of(new Entry("reasonGroups.BASIS", null)), refused.entries());
        assertEquals(0, calls.stream().filter(call -> call.startsWith("account")).count());
        assertEquals(List.of(), agreements.calls());
    }

    @Test
    void create_policyGroups_notEligibleInOrder() {
        assertEquals(List.of("reasonGroups.UNIT"), refusedFields(service(), "U2"));

        // brokerage-agreement BR-3(d): the landlord's account is a staff account
        accounts.answer(OWNER, false);
        assertEquals(List.of("reasonGroups.OWNER"), refusedFields(service(), "U1"));

        bases.basis(LEAD, basis("SUSPENDED", BASIS.units().toArray(Unit[]::new)));
        assertEquals(List.of("reasonGroups.BASIS", "reasonGroups.UNIT", "reasonGroups.OWNER"),
                refusedFields(service(), "U2"));

        bases.basis(LEAD, BASIS);
        accounts.answer(OWNER, true);
        assertEquals(List.of("reasonGroups.BASIS"), refusedFields(service(), "U9"));

        assertEquals(List.of(), agreements.all());
        assertEquals(0, agreements.count("create"));
        assertEquals(List.of(), trail.events());
    }

    /**
     * OW-1, US-1 AC-2: a landlord who cannot sign in and holds no staff role meets brokerage-agreement BR-4; what property
     * says of a locked account arrives as its own reasons, never as OWNER.
     */
    @Test
    void create_landlordCannotSignInNotStaff_created() {
        accounts.cannotSignIn(OWNER);

        assertEquals(new AgreementCreateResult("A1"), service().create(command("U1"), VIEWER));

        assertEquals(1, agreements.all().size());
        assertEquals(List.of("forUpdate " + LEAD + " " + SALE, "basis " + LEAD, "account " + OWNER), calls);
    }

    @Test
    void create_availabilityDiffersOnly_created() {
        bases.basis(LEAD, basis("USABLE", new Unit("U1", "P101", List.of("AVAILABILITY_DIFFERS"))));

        assertEquals(new AgreementCreateResult("A1"), service().create(command("U1"), VIEWER));
        assertEquals(1, agreements.all().size());
    }

    @Test
    void create_unfinishedAgreementOnTheUnit_exists() {
        agreements.store(stored("A9", "L9", AgreementStatus.DRAFTING, VersionStatus.DRAFT));

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service().create(command("U1"), VIEWER));

        assertEquals(Reason.AGREEMENT_EXISTS, refused.reason());
        assertEquals(List.of(), refused.entries());
        assertEquals(0, agreements.count("create"));
        assertEquals(List.of(), trail.events());

        InMemoryAgreementRepository cancelled = new InMemoryAgreementRepository()
                .store(stored("A8", "L9", AgreementStatus.CANCELLED, VersionStatus.CANCELLED));
        AgreementCommandService service = new AgreementCommandService(leads, bases, accounts, cancelled, trail,
                ids::next, switches, passwords, new TransactionTemplate(new NoDatabaseTransactions()),
                new RecordingEventOutboxPort(), new InMemoryAgreementSuspensionRepository(),
                NoLockWaits.transaction(), new NoLockWaits(), new InMemoryPhotoConsentWithdrawalRepository());
        assertEquals(new AgreementCreateResult("A1"), service.create(command("U1"), VIEWER));
        assertEquals(2, cancelled.all().size());
    }

    @Test
    void create_unitWithoutCode_keepsNullCode() {
        bases.basis(LEAD, basis("USABLE", new Unit("U3", null, List.of())));

        service().create(command("U3"), VIEWER);

        assertNull(agreements.all().get(0).getUnitCodeOrNull());
    }

    // ==================== E05-S3: editing the draft (spec 3.1, S3-D2 to S3-D5, S3-D10) ====================

    @Test
    void editDraft_assignedSale_writesContentAndOneEvent() {
        BrokerageAgreement before = storeDraft("U1", AgreementStatus.DRAFTING, VersionStatus.DRAFT);

        service().editDraft(draftCommand(0L), VIEWER);

        BrokerageAgreement stored = agreements.findById(AGREEMENT).orElseThrow();
        assertEquals(1L, stored.getRowVersionOrNull());
        assertEquals(before.getUnitId(), stored.getUnitId());
        assertEquals(before.getOwnerUserIdOrNull(), stored.getOwnerUserIdOrNull());
        assertEquals(before.getBasisLeadId(), stored.getBasisLeadId());
        assertEquals(before.getStatus(), stored.getStatus());
        assertEquals(before.getCreatedByUserId(), stored.getCreatedByUserId());
        assertEquals(before.getCreatedAt(), stored.getCreatedAt());
        AgreementVersion version = stored.getVersions().get(0);
        assertEquals(VersionStatus.DRAFT, version.getStatus());
        assertEquals("I1", version.getBasisIntakeId());
        assertEquals("S9", version.getCreatedByUserId());
        assertEquals(new AgreementPeriod(START, END), version.getPeriod());
        assertEquals(CONSENT, version.getPhotoConsent());
        assertEquals(TERMS, version.getTerms());
        assertEquals(1, trail.events().size());
        RecordingAgreementTrail.Event event = trail.events().get(0);
        assertEquals(new RecordingAgreementTrail.Event(AGREEMENT, 1, AgreementEventType.DRAFT_EDITED, SALE, event.at()),
                event);
        assertEquals(event.at(), stored.getUpdatedAt());
        assertEquals(event.at(), version.getUpdatedAt());
        assertEquals(0, event.at().getNano() % 1_000);
        assertEquals(List.of(), trail.accesses());
    }

    @Test
    void editDraft_steps_agreementThenLockedLeadThenBasisThenOwner() {
        storeDraft("U1", AgreementStatus.DRAFTING, VersionStatus.DRAFT);

        service().editDraft(draftCommand(0L), VIEWER);

        assertEquals(List.of("findById", "update"), agreements.calls());
        assertEquals(List.of("forUpdate " + LEAD + " " + SALE, "basis " + LEAD, "account " + OWNER), calls);
    }

    @Test
    void editDraft_typeOrPeriodRefused_beforeAnyRead() {
        storeDraft("U1", AgreementStatus.DRAFTING, VersionStatus.DRAFT);

        AgreementRefusedException type = assertThrows(AgreementRefusedException.class, () -> service().editDraft(
                new AgreementDraftCommand(AGREEMENT, 0L, "SALE", START, END, CONSENT, TERMS, BrokerageFee.NONE), VIEWER));
        assertEquals(Reason.VALIDATION_FAILED, type.reason());
        assertEquals(List.of(new Entry("transactionType", List.of("LONG_TERM_RENT"))), type.entries());

        AgreementPeriodException period = assertThrows(AgreementPeriodException.class, () -> service().editDraft(
                new AgreementDraftCommand(AGREEMENT, 0L, "LONG_TERM_RENT", START, LocalDate.parse("2028-01-02"),
                        CONSENT, TERMS, BrokerageFee.NONE), VIEWER));
        assertEquals("endDate", period.field());

        assertEquals(List.of(), calls);
        assertEquals(List.of(), agreements.calls());
        assertEquals(List.of(), trail.events());
    }

    @Test
    void editDraft_unknownMalformedOrHiddenLead_notFound() {
        storeDraft("U1", AgreementStatus.DRAFTING, VersionStatus.DRAFT);

        for (String id : List.of("a1", "01jagre0000000000000000001", "01JAGRE0000000000000000009")) {
            assertThrows(BrokerageNotFoundException.class, () -> service().editDraft(
                    new AgreementDraftCommand(id, 0L, "LONG_TERM_RENT", START, END, CONSENT, TERMS, BrokerageFee.NONE),
                    VIEWER), id);
        }
        assertEquals(List.of(), calls);
        assertEquals(List.of("findById"), agreements.calls());

        StaffViewer stranger = new StaffViewer("S3", Set.of("ROLE_SALE"));
        assertThrows(BrokerageNotFoundException.class, () -> service().editDraft(draftCommand(0L), stranger));

        assertEquals(List.of("forUpdate " + LEAD + " S3"), calls);
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
    }

    @Test
    void editDraft_notAssignee_refused() {
        storeDraft("U1", AgreementStatus.DRAFTING, VersionStatus.DRAFT);

        for (StaffViewer viewer : List.of(new StaffViewer("M", Set.of("ROLE_SALES_MANAGER")),
                new StaffViewer("S2", Set.of("ROLE_ADMIN", "ROLE_SUPER_ADMIN")),
                new StaffViewer(SALE, Set.of("ROLE_SALES_MANAGER")))) {
            AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                    () -> service().editDraft(draftCommand(0L), viewer), viewer.toString());

            assertEquals(Reason.AGREEMENT_NOT_ASSIGNEE, refused.reason());
            assertEquals(List.of(), refused.entries());
        }
        assertEquals(0, calls.stream().filter(call -> call.startsWith("basis")).count());
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
    }

    @Test
    void editDraft_noDraft_notDraft() {
        for (AgreementStatus status : List.of(AgreementStatus.DRAFTING, AgreementStatus.CANCELLED)) {
            VersionStatus versionStatus = status == AgreementStatus.DRAFTING ? VersionStatus.AWAITING_OWNER
                    : VersionStatus.CANCELLED;
            storeDraft("U1", status, versionStatus);

            AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                    () -> service().editDraft(draftCommand(0L), VIEWER), status.name());

            assertEquals(Reason.AGREEMENT_NOT_DRAFT, refused.reason());
            assertEquals("This agreement has no draft to edit.", refused.getMessage());
            assertEquals(List.of(), refused.entries());
        }
        assertEquals(0, calls.stream().filter(call -> call.startsWith("basis")).count());
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
    }

    @Test
    void editDraft_staleDataVersion_concurrentModificationWithEntry() {
        storeDraft("U1", AgreementStatus.DRAFTING, VersionStatus.DRAFT);

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service().editDraft(draftCommand(1L), VIEWER));

        assertEquals(Reason.CONCURRENT_MODIFICATION, refused.reason());
        assertEquals("Something changed at the same time. Try again.", refused.getMessage());
        assertEquals(List.of(new Entry("expectedDataVersion", null)), refused.entries());
        assertEquals(0, calls.stream().filter(call -> call.startsWith("basis")).count());
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
    }

    @Test
    void editDraft_basisNotTheDraftsOrPolicyGroups_notEligibleInOrder() {
        storeDraft("U1", AgreementStatus.DRAFTING, VersionStatus.DRAFT);
        InMemoryIntakeBasisPort none = new InMemoryIntakeBasisPort(calls);
        assertEquals(List.of("reasonGroups.BASIS"), refusedDraftFields(
                new AgreementCommandService(leads, none, accounts, agreements, trail, ids::next, switches,
                        passwords, new TransactionTemplate(new NoDatabaseTransactions()),
                        new RecordingEventOutboxPort(), new InMemoryAgreementSuspensionRepository(),
                        NoLockWaits.transaction(), new NoLockWaits(), new InMemoryPhotoConsentWithdrawalRepository())));

        calls.clear();
        bases.basis(LEAD, new IntakeBasisFacts("I2", "P1", "USABLE", BASIS.units(), LANDLORD, HOLDINGS));
        assertEquals(List.of("reasonGroups.BASIS"), refusedDraftFields(service()));
        assertEquals(0, calls.stream().filter(call -> call.startsWith("account")).count());

        bases.basis(LEAD, BASIS);
        storeDraft("U2", AgreementStatus.DRAFTING, VersionStatus.DRAFT);
        assertEquals(List.of("reasonGroups.UNIT"), refusedDraftFields(service()));

        bases.basis(LEAD, basis("SUSPENDED", BASIS.units().toArray(Unit[]::new)));
        // brokerage-agreement BR-3(d): the landlord's account is a staff account
        accounts.answer(OWNER, false);
        assertEquals(List.of("reasonGroups.BASIS", "reasonGroups.UNIT", "reasonGroups.OWNER"),
                refusedDraftFields(service()));

        bases.basis(LEAD, basis("USABLE", new Unit("U2", "P102", List.of("PROPERTY_STOP"))));
        accounts.answer(OWNER, true);
        assertEquals(List.of("reasonGroups.PROPERTY"), refusedDraftFields(service()));

        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
    }

    @Test
    void editDraft_ownerPartyNoLongerDeclared_owner() {
        storeDraft("U1", AgreementStatus.DRAFTING, VersionStatus.DRAFT);
        OwnerIdentityFacts o2 = new OwnerIdentityFacts("USER", "O2");
        IntakeBasisFacts declaredO2 = new IntakeBasisFacts("I1", "P1", "USABLE", BASIS.units(), o2,
                List.of(new Holding(o2, "OWNER", "UNVERIFIED")));
        bases.basis(LEAD, declaredO2);
        accounts.answer("O2", true);

        assertEquals(List.of("reasonGroups.OWNER"), refusedDraftFields(service()));

        storeDraft("U2", AgreementStatus.DRAFTING, VersionStatus.DRAFT);
        assertEquals(List.of("reasonGroups.UNIT", "reasonGroups.OWNER"), refusedDraftFields(service()));
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
    }

    @Test
    void editDraft_availabilityDiffersOnly_saved() {
        storeDraft("U1", AgreementStatus.DRAFTING, VersionStatus.DRAFT);
        bases.basis(LEAD, basis("USABLE", new Unit("U1", "P101", List.of("AVAILABILITY_DIFFERS"))));

        service().editDraft(draftCommand(0L), VIEWER);

        assertEquals(1, agreements.count("update"));
        assertEquals(1, trail.events().size());
    }

    @Test
    void editDraft_lostGuardedUpdate_propagates() {
        storeDraft("U1", AgreementStatus.DRAFTING, VersionStatus.DRAFT);
        agreements.moveAfterNextRead();

        assertThrows(OptimisticLockingFailureException.class, () -> service().editDraft(draftCommand(0L), VIEWER));

        assertEquals(List.of("findById", "update"), agreements.calls());
        assertEquals(List.of(), trail.events());
    }

    // ==================== E05-S4: the fee policy through the edit (spec S4-D1, 5.2) ====================

    private static final BrokerageFee FEE = new BrokerageFee(
            FeeFormula.of(FeeFormulaType.PERCENT_OF_RENT, List.of(new FeeTier(1, 50), new FeeTier(12, 100)), null, null),
            7, FeeFormula.of(FeeFormulaType.NOT_CHARGED, null, null, null),
            new EarlyLeaseEndRefund(EarlyLeaseEndType.PARTIAL_REFUND, 50, 3), 90);

    @Test
    void editDraft_feePolicy_passedToTheDraft() {
        storeDraft("U1", AgreementStatus.DRAFTING, VersionStatus.DRAFT);

        service().editDraft(new AgreementDraftCommand(AGREEMENT, 0L, "LONG_TERM_RENT", START, END, CONSENT, TERMS, FEE),
                VIEWER);

        assertEquals(FEE, agreements.findById(AGREEMENT).orElseThrow().getVersions().get(0).getFee());

        service().editDraft(draftCommand(1L), VIEWER);

        assertEquals(BrokerageFee.NONE, agreements.findById(AGREEMENT).orElseThrow().getVersions().get(0).getFee());
        assertEquals(2, trail.events().size());
    }

    // ==================== E05-S4: sending the draft (spec 3.2, S4-D5 to S4-D9, S4-D11, S4-D13) ====================

    private static final List<String> ELEVEN = List.of("photoConsent", "terms.monthlyRent", "terms.deposit",
            "terms.minimumTermMonths", "terms.paymentPeriodMonths", "terms.mandatoryFees", "feePolicy.formula",
            "feePolicy.dueDays", "feePolicy.renewal", "feePolicy.earlyLeaseEnd", "feePolicy.protectionDays");

    @Test
    void sendDraft_complete_lockedAndOneEvent() {
        BrokerageAgreement before = storeComplete("U1", BrokerageFeeOf.COMPLETE);

        service().sendDraft(new AgreementSendCommand(AGREEMENT, 0L), VIEWER);

        BrokerageAgreement stored = agreements.findById(AGREEMENT).orElseThrow();
        assertEquals(AgreementStatus.AWAITING_CONFIRMATION, stored.getStatus());
        assertEquals(1L, stored.getRowVersionOrNull());
        assertEquals(before.getUnitId(), stored.getUnitId());
        assertEquals(before.getOwnerUserIdOrNull(), stored.getOwnerUserIdOrNull());
        assertEquals(before.getBasisLeadId(), stored.getBasisLeadId());
        assertEquals(before.getCreatedByUserId(), stored.getCreatedByUserId());
        assertEquals(before.getCreatedAt(), stored.getCreatedAt());
        AgreementVersion version = stored.getVersions().get(0);
        assertEquals(VersionStatus.AWAITING_OWNER, version.getStatus());
        assertEquals(CONSENT, version.getPhotoConsent());
        assertEquals(TERMS, version.getTerms());
        assertEquals(FEE, version.getFee());
        assertEquals("S9", version.getCreatedByUserId());
        assertEquals(1, trail.events().size());
        RecordingAgreementTrail.Event event = trail.events().get(0);
        assertEquals(new RecordingAgreementTrail.Event(AGREEMENT, 1, AgreementEventType.VERSION_SENT, SALE, event.at()),
                event);
        assertEquals(event.at(), version.getSentAtOrNull());
        assertEquals(event.at(), version.getUpdatedAt());
        assertEquals(event.at(), stored.getUpdatedAt());
        assertEquals(0, event.at().getNano() % 1_000);
        assertEquals(List.of(), trail.accesses());
        assertEquals(List.of("findById", "update", "findById"), agreements.calls());
        assertEquals(List.of("forUpdate " + LEAD + " " + SALE, "basis " + LEAD, "account " + OWNER), calls);
    }

    @Test
    void sendDraft_stepOrder_firstFailingStepAnswers() {
        StaffViewer manager = new StaffViewer("M", Set.of("ROLE_SALES_MANAGER"));
        storeDraft("U1", AgreementStatus.DRAFTING, VersionStatus.AWAITING_OWNER);
        assertEquals(Reason.AGREEMENT_NOT_ASSIGNEE, sendRefused(new AgreementSendCommand(AGREEMENT, 5L), manager).reason());
        assertEquals(Reason.AGREEMENT_NOT_DRAFT, sendRefused(new AgreementSendCommand(AGREEMENT, 5L), VIEWER).reason());

        storeDraft("U2", AgreementStatus.DRAFTING, VersionStatus.DRAFT);
        assertEquals(Reason.CONCURRENT_MODIFICATION,
                sendRefused(new AgreementSendCommand(AGREEMENT, 5L), VIEWER).reason());
        assertEquals(Reason.AGREEMENT_VERSION_INCOMPLETE,
                sendRefused(new AgreementSendCommand(AGREEMENT, 0L), VIEWER).reason());

        storeComplete("U2", BrokerageFeeOf.COMPLETE);
        switches = FixedAgreementSwitches.off();
        assertEquals(Reason.AGREEMENT_NOT_ELIGIBLE, sendRefused(new AgreementSendCommand(AGREEMENT, 0L), VIEWER).reason());

        assertNothingSent();
    }

    @Test
    void sendDraft_notAssignee_refused() {
        storeComplete("U1", BrokerageFeeOf.COMPLETE);

        for (StaffViewer viewer : List.of(new StaffViewer("M", Set.of("ROLE_SALES_MANAGER")),
                new StaffViewer("S2", Set.of("ROLE_ADMIN", "ROLE_SUPER_ADMIN")),
                new StaffViewer(SALE, Set.of("ROLE_SALES_MANAGER")))) {
            AgreementRefusedException refused = sendRefused(new AgreementSendCommand(AGREEMENT, 0L), viewer);

            assertEquals(Reason.AGREEMENT_NOT_ASSIGNEE, refused.reason());
            assertEquals(List.of(), refused.entries());
        }
        assertEquals(0, calls.stream().filter(call -> call.startsWith("basis")).count());
        assertNothingSent();

        StaffViewer stranger = new StaffViewer("S3", Set.of("ROLE_SALE"));
        assertThrows(BrokerageNotFoundException.class,
                () -> service().sendDraft(new AgreementSendCommand(AGREEMENT, 0L), stranger));
        for (String id : List.of("a1", "01jagre0000000000000000001", "01JAGRE0000000000000000009")) {
            assertThrows(BrokerageNotFoundException.class,
                    () -> service().sendDraft(new AgreementSendCommand(id, 0L), VIEWER), id);
        }
        assertNothingSent();
    }

    @Test
    void sendDraft_noDraft_notDraft() {
        for (AgreementStatus status : List.of(AgreementStatus.DRAFTING, AgreementStatus.AWAITING_CONFIRMATION,
                AgreementStatus.CANCELLED)) {
            VersionStatus versionStatus = status == AgreementStatus.CANCELLED ? VersionStatus.CANCELLED
                    : VersionStatus.AWAITING_OWNER;
            storeDraft("U1", status, versionStatus);

            AgreementRefusedException refused = sendRefused(new AgreementSendCommand(AGREEMENT, 0L), VIEWER);

            assertEquals(Reason.AGREEMENT_NOT_DRAFT, refused.reason(), status.name());
            assertEquals("This agreement has no draft to edit.", refused.getMessage());
            assertEquals(List.of(), refused.entries());
        }
        assertEquals(0, calls.stream().filter(call -> call.startsWith("basis")).count());
        assertNothingSent();
    }

    @Test
    void sendDraft_staleDataVersion_concurrentModification() {
        storeComplete("U1", BrokerageFeeOf.COMPLETE);

        AgreementRefusedException refused = sendRefused(new AgreementSendCommand(AGREEMENT, 1L), VIEWER);

        assertEquals(Reason.CONCURRENT_MODIFICATION, refused.reason());
        assertEquals(List.of(new Entry("expectedDataVersion", null)), refused.entries());
        assertEquals(0, calls.stream().filter(call -> call.startsWith("basis")).count());
        assertNothingSent();
    }

    @Test
    void sendDraft_incomplete_partsInOrder() {
        storeDraft("U1", AgreementStatus.DRAFTING, VersionStatus.DRAFT);

        AgreementRefusedException created = sendRefused(new AgreementSendCommand(AGREEMENT, 0L), VIEWER);

        assertEquals(Reason.AGREEMENT_VERSION_INCOMPLETE, created.reason());
        assertEquals(409, created.reason().status());
        assertEquals("This version cannot be sent yet: a part is missing.", created.getMessage());
        assertEquals("This part is missing.", created.reason().entryMessageOrNull());
        assertEquals(ELEVEN, created.entries().stream().map(Entry::field).toList());
        assertTrue(created.entries().stream().allMatch(entry -> entry.allowedValuesOrNull() == null));

        storeComplete("U1", BrokerageFeeOf.WITHOUT_DUE_DAYS);
        assertEquals(List.of(new Entry("feePolicy.dueDays", null)),
                sendRefused(new AgreementSendCommand(AGREEMENT, 0L), VIEWER).entries());
        assertEquals(0, calls.stream().filter(call -> call.startsWith("basis")).count());
        assertNothingSent();
    }

    @Test
    void sendDraft_notEligible_groups() {
        storeComplete("U2", BrokerageFeeOf.COMPLETE);
        assertEquals(List.of("reasonGroups.UNIT"), sendRefusedFields());

        storeComplete("U1", BrokerageFeeOf.COMPLETE);
        bases.basis(LEAD, new IntakeBasisFacts("I2", "P1", "USABLE", BASIS.units(), LANDLORD, HOLDINGS));
        assertEquals(List.of("reasonGroups.BASIS"), sendRefusedFields());

        bases.basis(LEAD, basis("SUSPENDED", BASIS.units().toArray(Unit[]::new)));
        // brokerage-agreement BR-3(d): the landlord's account is a staff account
        accounts.answer(OWNER, false);
        assertEquals(List.of("reasonGroups.BASIS", "reasonGroups.OWNER"), sendRefusedFields());

        OwnerIdentityFacts o2 = new OwnerIdentityFacts("USER", "O2");
        bases.basis(LEAD, new IntakeBasisFacts("I1", "P1", "USABLE", BASIS.units(), o2,
                List.of(new Holding(o2, "OWNER", "UNVERIFIED"))));
        accounts.answer("O2", true);
        assertEquals(List.of("reasonGroups.OWNER"), sendRefusedFields());

        assertNothingSent();

        bases.basis(LEAD, basis("USABLE", new Unit("U1", "P101", List.of("AVAILABILITY_DIFFERS"))));
        accounts.answer(OWNER, true);
        service().sendDraft(new AgreementSendCommand(AGREEMENT, 0L), VIEWER);
        assertEquals(VersionStatus.AWAITING_OWNER,
                agreements.findById(AGREEMENT).orElseThrow().getVersions().get(0).getStatus());
    }

    /** brokerage-agreement BR-19 (spec S4-D8): the switch answers last, so every other refusal still tells the Sale. */
    @Test
    void sendDraft_switchOff_refusedLastNothingWritten() {
        storeComplete("U1", BrokerageFeeOf.COMPLETE);
        switches = FixedAgreementSwitches.off();

        AgreementRefusedException refused = sendRefused(new AgreementSendCommand(AGREEMENT, 0L), VIEWER);

        assertEquals(Reason.AGREEMENT_SENDING_NOT_AVAILABLE, refused.reason());
        assertEquals(409, refused.reason().status());
        assertEquals("Sending to owners is not open on this server.", refused.getMessage());
        assertEquals(List.of(), refused.entries());
        assertEquals(List.of("forUpdate " + LEAD + " " + SALE, "basis " + LEAD, "account " + OWNER), calls);
        assertNothingSent();
    }

    @Test
    void sendDraft_lostGuardedUpdate_propagatesNoEvent() {
        storeComplete("U1", BrokerageFeeOf.COMPLETE);
        agreements.moveAfterNextRead();

        assertThrows(OptimisticLockingFailureException.class,
                () -> service().sendDraft(new AgreementSendCommand(AGREEMENT, 0L), VIEWER));

        assertEquals(List.of("findById", "update"), agreements.calls());
        assertEquals(List.of(), trail.events());
    }

    /**
     * Pin (E05-S5 spec section 10, U-1, U-5): a DRAFTING agreement whose version 1 the owner answered and whose version 2
     * is a complete draft sends version 2 as it sends a first draft, and keeps version 1 as it was.
     */
    @Test
    void sendDraft_secondVersionAfterAnAnsweredOne_sent() {
        Instant at = Instant.parse("2026-11-01T00:00:00Z");
        Instant firstSent = Instant.parse("2026-11-02T00:00:00Z");
        AgreementPeriod period = new AgreementPeriod(START, START.plusMonths(6));
        AgreementVersion first = AgreementVersion.load("V1", 1, VersionStatus.OWNER_REJECTED, period, LEAD, "I1", "S9",
                at, firstSent, CONSENT, TERMS, FEE, firstSent);
        AgreementVersion second = AgreementVersion.load("V2", 2, VersionStatus.DRAFT, period, LEAD, "I1", "S9", at, at,
                CONSENT, TERMS, FEE, null);
        agreements.store(BrokerageAgreement.load(AGREEMENT, "U1", "P101", "P1", TransactionType.LONG_TERM_RENT, OWNER,
                LEAD, AgreementStatus.DRAFTING, "S9", at, at, 0L, List.of(first, second)));

        service().sendDraft(new AgreementSendCommand(AGREEMENT, 0L), VIEWER);

        BrokerageAgreement stored = agreements.findById(AGREEMENT).orElseThrow();
        assertEquals(AgreementStatus.AWAITING_CONFIRMATION, stored.getStatus());
        assertEquals(2, stored.getVersions().size());
        assertEquals(1, trail.events().size());
        RecordingAgreementTrail.Event event = trail.events().get(0);
        assertEquals(new RecordingAgreementTrail.Event(AGREEMENT, 2, AgreementEventType.VERSION_SENT, SALE, event.at()),
                event);
        AgreementVersion sent = stored.getVersions().get(1);
        assertEquals("V2", sent.getId());
        assertEquals(VersionStatus.AWAITING_OWNER, sent.getStatus());
        assertEquals(event.at(), sent.getSentAtOrNull());
        assertEquals(event.at(), stored.getUpdatedAt());
        AgreementVersion kept = stored.getVersions().get(0);
        assertEquals("V1", kept.getId());
        assertEquals(VersionStatus.OWNER_REJECTED, kept.getStatus());
        assertEquals(firstSent, kept.getSentAtOrNull());
        assertEquals(firstSent, kept.getUpdatedAt());
        assertEquals(period, kept.getPeriod());
        assertEquals(CONSENT, kept.getPhotoConsent());
        assertEquals(TERMS, kept.getTerms());
        assertEquals(FEE, kept.getFee());
    }

    // ==================== E05-S5: the owner's confirmation (spec 3.2, S5-D4 to S5-D6) ====================

    private static final String AGREEMENT_2 = "01JAGRE0000000000000000002";

    /** OC-1, OC-2: each version recorded on its own, with its own history row, in agreement id order. */
    @Test
    void confirmByOwner_answerable_eachRecordedWithItsRow() {
        bases.basis(LEAD, basis("USABLE", new Unit("U1", "P101", List.of()), new Unit("U3", "P103", List.of())));
        storeSent(AGREEMENT, "U1", clock().minus(1, ChronoUnit.HOURS));
        storeSent(AGREEMENT_2, "U3", clock().minus(2, ChronoUnit.HOURS));

        service().confirmByOwner(confirm(AGREEMENT_2, AGREEMENT), OWNER);

        assertEquals(2, trail.events().size());
        RecordingAgreementTrail.Event first = trail.events().get(0);
        Instant at = first.at();
        assertEquals(new RecordingAgreementTrail.Event(AGREEMENT, 1, AgreementEventType.OWNER_CONFIRMED, OWNER, at),
                first);
        assertEquals(new RecordingAgreementTrail.Event(AGREEMENT_2, 1, AgreementEventType.OWNER_CONFIRMED, OWNER, at),
                trail.events().get(1));
        for (String id : List.of(AGREEMENT, AGREEMENT_2)) {
            BrokerageAgreement stored = agreements.findById(id).orElseThrow();
            assertEquals(AgreementStatus.AWAITING_CONFIRMATION, stored.getStatus(), id);
            assertEquals(1L, stored.getRowVersionOrNull(), id);
            assertEquals(at, stored.getUpdatedAt(), id);
            AgreementVersion version = stored.getVersions().get(0);
            assertEquals(VersionStatus.OWNER_CONFIRMED, version.getStatus(), id);
            assertEquals(OwnerAnswer.confirmed(OWNER, AgreementStatement.VERSION, at), version.getOwnerAnswerOrNull());
            assertEquals(CONSENT, version.getPhotoConsent());
            assertEquals(TERMS, version.getTerms());
            assertEquals(FEE, version.getFee());
        }
        assertEquals(0, at.getNano() % 1_000);
        assertEquals(List.of(), trail.accesses());
        assertEquals(List.of(new RecordingAccountPasswordPort.Check(OWNER, false)), passwords.checks());
    }

    /** OC-5, US-2 AC-1: one not-found for every caller and id that is not the caller's sent version, before the password. */
    @Test
    void confirmByOwner_notBound_notFoundBeforePassword() {
        storeSent(AGREEMENT, "U1", clock().minus(1, ChronoUnit.HOURS));
        storeSent(AGREEMENT_2, "U1", null);
        accounts.answer("O2", true);
        List<Executable> notFound = List.of(
                () -> service().confirmByOwner(confirm(AGREEMENT), "O2"),
                () -> service().confirmByOwner(items(new AgreementVersionInput("a1", 1)), OWNER),
                () -> service().confirmByOwner(items(new AgreementVersionInput("01jagre0000000000000000001", 1)), OWNER),
                () -> service().confirmByOwner(confirm("01JAGRE0000000000000000009"), OWNER),
                () -> service().confirmByOwner(items(new AgreementVersionInput(AGREEMENT, 2)), OWNER),
                () -> service().confirmByOwner(confirm(AGREEMENT_2), OWNER),
                () -> service().confirmByOwner(confirm(AGREEMENT, "01JAGRE0000000000000000009"), OWNER));

        for (int index = 0; index < notFound.size(); index++) {
            assertThrows(BrokerageNotFoundException.class, notFound.get(index), "case " + index);
        }
        accounts.answer(OWNER, false);
        assertThrows(BrokerageNotFoundException.class, () -> service().confirmByOwner(confirm(AGREEMENT), OWNER));

        assertEquals(List.of(), passwords.checks());
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
    }

    /**
     * OW-10, US-2 AC-1: a signed-in caller is asked whether they may sign in, not only whether they are staff: an owner who
     * is locked and holds no staff role gets the one not-found, and nothing is read after that question.
     */
    @Test
    void confirmByOwner_callerCannotSignInNotStaff_notFoundNothingRead() {
        storeSent(AGREEMENT, "U1", clock().minus(1, ChronoUnit.HOURS));
        accounts.cannotSignIn(OWNER);

        assertThrows(BrokerageNotFoundException.class, () -> service().confirmByOwner(confirm(AGREEMENT), OWNER));

        assertEquals(List.of("account " + OWNER), calls);
        assertEquals(List.of(), agreements.calls());
        assertEquals(List.of(), passwords.checks());
        assertEquals(List.of(), trail.events());
    }

    /**
     * RE-6 (brokerage-agreement US-2 AC-2, BR-17): the agreement of a landlord record is nobody's to confirm online, not
     * even for a caller whose user id is the record's id: the one not-found, before the password.
     */
    @Test
    void confirmByOwner_recordWithTheCallersId_notFound() {
        storeSentOfRecord(AGREEMENT, "U1", OWNER, clock().minus(1, ChronoUnit.HOURS));

        assertThrows(BrokerageNotFoundException.class, () -> service().confirmByOwner(confirm(AGREEMENT), OWNER));

        assertEquals(List.of(), passwords.checks());
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
    }

    @Test
    void confirmByOwner_outdatedStatement_conflictBeforePassword() {
        storeSent(AGREEMENT, "U1", clock().minus(1, ChronoUnit.HOURS));

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service().confirmByOwner(new AgreementConfirmCommand("secret", "old",
                        List.of(new AgreementVersionInput(AGREEMENT, 1))), OWNER));

        assertEquals(Reason.AGREEMENT_STATEMENT_OUTDATED, refused.reason());
        assertEquals(409, refused.reason().status());
        assertEquals("The confirmation text has changed. Read it again.", refused.getMessage());
        assertEquals(List.of(), refused.entries());
        assertEquals(List.of(), passwords.checks());
        assertEquals(0, agreements.count("update"));
    }

    /** OC-3: a wrong password answers on the field alone and writes nothing. */
    @Test
    void confirmByOwner_wrongPassword_validationOnCurrentPassword() {
        storeSent(AGREEMENT, "U1", clock().minus(1, ChronoUnit.HOURS));
        passwords.answer(PasswordCheck.Outcome.WRONG);

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service().confirmByOwner(confirm(AGREEMENT), OWNER));

        assertEquals(Reason.VALIDATION_FAILED, refused.reason());
        assertEquals(List.of(new Entry("currentPassword", null)), refused.entries());
        assertEquals(List.of(new RecordingAccountPasswordPort.Check(OWNER, false)), passwords.checks());
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
    }

    @Test
    void confirmByOwner_locked_accountLocked() {
        storeSent(AGREEMENT, "U1", clock().minus(1, ChronoUnit.HOURS));
        passwords.answer(PasswordCheck.Outcome.LOCKED);

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service().confirmByOwner(confirm(AGREEMENT), OWNER));

        assertEquals(Reason.ACCOUNT_LOCKED, refused.reason());
        assertEquals(423, refused.reason().status());
        assertEquals("Too many wrong passwords. Try again later.", refused.getMessage());
        assertEquals(List.of(), refused.entries());
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
    }

    /** E05-S5 spec S5-D4: the password runs outside any transaction, so a refused command keeps auth's count. */
    @Test
    void confirmByOwner_passwordCheckedOutsideTransaction() {
        storeSent(AGREEMENT, "U1", clock().minus(1, ChronoUnit.HOURS));
        NoDatabaseTransactions transactions = new NoDatabaseTransactions();
        AgreementCommandService service = new AgreementCommandService(leads, bases, accounts, agreements, trail,
                ids::next, switches, passwords, new TransactionTemplate(transactions),
                new RecordingEventOutboxPort(), new InMemoryAgreementSuspensionRepository(),
                new CommandTransaction(new NoLockWaits(), transactions), new NoLockWaits(),
                new InMemoryPhotoConsentWithdrawalRepository());

        service.confirmByOwner(confirm(AGREEMENT), OWNER);

        assertEquals(List.of(new RecordingAccountPasswordPort.Check(OWNER, false)), passwords.checks());
        assertEquals(2, transactions.begun);
    }

    /** OC-2, OC-6: a batch with one version past its deadline refuses on that item alone and writes nothing at all. */
    @Test
    void confirmByOwner_notAwaiting_entryPerFailingItem() {
        storeSent(AGREEMENT, "U1", clock().minus(1, ChronoUnit.HOURS));
        storeSent(AGREEMENT_2, "U1", clock().minus(Duration.ofDays(7)).minusSeconds(1));

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service().confirmByOwner(confirm(AGREEMENT, AGREEMENT_2), OWNER));

        assertEquals(Reason.AGREEMENT_NOT_AWAITING_OWNER, refused.reason());
        assertEquals("This version is not waiting for your answer.", refused.getMessage());
        assertEquals(List.of(new Entry("versions[1]", null)), refused.entries());
        assertEquals("This version cannot be answered now.", refused.reason().entryMessageOrNull());
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());

        Instant answered = clock().minus(30, ChronoUnit.MINUTES);
        agreements.store(BrokerageAgreement.load(AGREEMENT, "U1", "P101", "P1", TransactionType.LONG_TERM_RENT, OWNER,
                LEAD, AgreementStatus.AWAITING_CONFIRMATION, "S9", answered, answered, 1L, List.of(AgreementVersion.load(
                        "V1", 1, VersionStatus.OWNER_CONFIRMED, new AgreementPeriod(START, START.plusMonths(6)), LEAD,
                        "I1", "S9", answered, answered, CONSENT, TERMS, FEE, clock().minus(1, ChronoUnit.HOURS),
                        OwnerAnswer.confirmed(OWNER, AgreementStatement.VERSION, answered)))));
        AgreementRefusedException answeredRefusal = assertThrows(AgreementRefusedException.class,
                () -> service().confirmByOwner(confirm(AGREEMENT), OWNER));
        assertEquals(List.of(new Entry("versions[0]", null)), answeredRefusal.entries());
        assertEquals(OwnerAnswer.confirmed(OWNER, AgreementStatement.VERSION, answered),
                agreements.findById(AGREEMENT).orElseThrow().getVersions().get(0).getOwnerAnswerOrNull());
    }

    /** OC-4, US-2 AC-5: the basis, the stops and the owner are checked again at confirmation, per item. */
    @Test
    void confirmByOwner_stopped_reasonGroupsPerItem() {
        storeSent(AGREEMENT, "U1", clock().minus(1, ChronoUnit.HOURS));
        bases.basis(LEAD, basis("SUSPENDED", new Unit("U1", "P101", List.of())));

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service().confirmByOwner(confirm(AGREEMENT), OWNER));

        assertEquals(Reason.AGREEMENT_NOT_ELIGIBLE, refused.reason());
        assertEquals(List.of(new Entry("versions[0].reasonGroups.BASIS", null)), refused.entries());
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());

        bases.basis(LEAD, basis("USABLE", new Unit("U1", "P101", List.of("AVAILABILITY_DIFFERS"))));
        service().confirmByOwner(confirm(AGREEMENT), OWNER);
        assertEquals(VersionStatus.OWNER_CONFIRMED,
                agreements.findById(AGREEMENT).orElseThrow().getVersions().get(0).getStatus());
    }

    // ==================== E05-S5: the owner's rejection (spec 3.3, S5-D7, S5-D9) ====================

    /** RJ-1: declined with the trimmed reason, the agreement drafting again, no password asked. */
    @Test
    void rejectByOwner_answerable_rejectedDraftingNoPassword() {
        storeSent(AGREEMENT, "U1", clock().minus(1, ChronoUnit.HOURS));

        service().rejectByOwner(new AgreementRejectCommand(AGREEMENT, 1, "  The rent is too low.  "), OWNER);

        BrokerageAgreement stored = agreements.findById(AGREEMENT).orElseThrow();
        assertEquals(1, trail.events().size());
        RecordingAgreementTrail.Event event = trail.events().get(0);
        Instant at = event.at();
        assertEquals(new RecordingAgreementTrail.Event(AGREEMENT, 1, AgreementEventType.OWNER_REJECTED, OWNER, at), event);
        assertEquals(AgreementStatus.DRAFTING, stored.getStatus());
        assertEquals(1L, stored.getRowVersionOrNull());
        AgreementVersion version = stored.getVersions().get(0);
        assertEquals(VersionStatus.OWNER_REJECTED, version.getStatus());
        assertEquals(OwnerAnswer.rejected(OWNER, "The rent is too low.", at), version.getOwnerAnswerOrNull());
        assertEquals(TERMS, version.getTerms());
        assertEquals(List.of(), passwords.checks());
        assertEquals(List.of(), trail.accesses());

        storeSent(AGREEMENT_2, "U1", clock().minus(1, ChronoUnit.HOURS));
        service().rejectByOwner(new AgreementRejectCommand(AGREEMENT_2, 1, "   "), OWNER);
        assertEquals(null, agreements.findById(AGREEMENT_2).orElseThrow().getVersions().get(0).getOwnerAnswerOrNull()
                .rejectionReasonOrNull());
    }

    /** RJ-1, US-2 AC-1: another owner, a non-owner and every id that is not the caller's sent version get one not-found. */
    @Test
    void rejectByOwner_notBound_notFound() {
        storeSent(AGREEMENT, "U1", clock().minus(1, ChronoUnit.HOURS));
        storeSent(AGREEMENT_2, "U1", null);
        accounts.answer("O2", true);
        List<Executable> notFound = List.of(
                () -> service().rejectByOwner(new AgreementRejectCommand(AGREEMENT, 1, null), "O2"),
                () -> service().rejectByOwner(new AgreementRejectCommand("a1", 1, null), OWNER),
                () -> service().rejectByOwner(new AgreementRejectCommand("01JAGRE0000000000000000009", 1, null), OWNER),
                () -> service().rejectByOwner(new AgreementRejectCommand(AGREEMENT, 2, null), OWNER),
                () -> service().rejectByOwner(new AgreementRejectCommand(AGREEMENT_2, 1, null), OWNER));

        for (int index = 0; index < notFound.size(); index++) {
            assertThrows(BrokerageNotFoundException.class, notFound.get(index), "case " + index);
        }
        accounts.answer(OWNER, false);
        assertThrows(BrokerageNotFoundException.class,
                () -> service().rejectByOwner(new AgreementRejectCommand(AGREEMENT, 1, null), OWNER));

        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
    }

    /** OW-10, US-2 AC-1: as {@link #confirmByOwner_callerCannotSignInNotStaff_notFoundNothingRead()}, for the rejection. */
    @Test
    void rejectByOwner_callerCannotSignInNotStaff_notFoundNothingRead() {
        storeSent(AGREEMENT, "U1", clock().minus(1, ChronoUnit.HOURS));
        accounts.cannotSignIn(OWNER);

        assertThrows(BrokerageNotFoundException.class,
                () -> service().rejectByOwner(new AgreementRejectCommand(AGREEMENT, 1, null), OWNER));

        assertEquals(List.of("account " + OWNER), calls);
        assertEquals(List.of(), agreements.calls());
        assertEquals(List.of(), trail.events());
    }

    /** RE-6: as {@link #confirmByOwner_recordWithTheCallersId_notFound()}, for the rejection. */
    @Test
    void rejectByOwner_recordWithTheCallersId_notFound() {
        storeSentOfRecord(AGREEMENT, "U1", OWNER, clock().minus(1, ChronoUnit.HOURS));

        assertThrows(BrokerageNotFoundException.class,
                () -> service().rejectByOwner(new AgreementRejectCommand(AGREEMENT, 1, null), OWNER));

        assertEquals(List.of(), passwords.checks());
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
    }

    @Test
    void rejectByOwner_lapsedOrAnswered_notAwaitingNoEntry() {
        storeSent(AGREEMENT, "U1", clock().minus(Duration.ofDays(7)).minusSeconds(1));
        Instant answered = clock().minus(30, ChronoUnit.MINUTES);
        agreements.store(BrokerageAgreement.load(AGREEMENT_2, "U1", "P101", "P1", TransactionType.LONG_TERM_RENT, OWNER,
                LEAD, AgreementStatus.AWAITING_CONFIRMATION, "S9", answered, answered, 1L, List.of(AgreementVersion.load(
                        "V2", 1, VersionStatus.OWNER_CONFIRMED, new AgreementPeriod(START, START.plusMonths(6)), LEAD,
                        "I1", "S9", answered, answered, CONSENT, TERMS, FEE, clock().minus(1, ChronoUnit.HOURS),
                        OwnerAnswer.confirmed(OWNER, AgreementStatement.VERSION, answered)))));

        for (String id : List.of(AGREEMENT, AGREEMENT_2)) {
            AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                    () -> service().rejectByOwner(new AgreementRejectCommand(id, 1, "No"), OWNER), id);

            assertEquals(Reason.AGREEMENT_NOT_AWAITING_OWNER, refused.reason());
            assertEquals(List.of(), refused.entries());
        }
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
    }

    /**
     * OP-6 (unit part), E05-S11 spec S11-D16 item 4: where the landlord's online answers are switched off, the
     * confirmation answers 404 as its first statement: no read, no password check.
     */
    @Test
    void confirmByOwner_onlineAnswersOff_notFoundNoRead() {
        storeSent(AGREEMENT, "U1", clock().minus(1, ChronoUnit.HOURS));
        switches = FixedAgreementSwitches.onlineAnswersOff();

        assertThrows(BrokerageNotFoundException.class, () -> service().confirmByOwner(confirm(AGREEMENT), OWNER));

        assertEquals(List.of(), agreements.calls());
        assertEquals(List.of(), calls);
        assertEquals(List.of(), passwords.checks());
        assertEquals(List.of(), trail.events());
    }

    /**
     * OP-6 (unit part), E05-S11 spec S11-D16 item 4: where the landlord's online answers are switched off, the rejection
     * answers 404 as its first statement, before the reason's rule and any read.
     */
    @Test
    void rejectByOwner_onlineAnswersOff_notFoundNoRead() {
        storeSent(AGREEMENT, "U1", clock().minus(1, ChronoUnit.HOURS));
        switches = FixedAgreementSwitches.onlineAnswersOff();

        for (String reason : java.util.Arrays.asList(null, "The rent is too low.", "Too\u202Elow")) {
            assertThrows(BrokerageNotFoundException.class,
                    () -> service().rejectByOwner(new AgreementRejectCommand(AGREEMENT, 1, reason), OWNER), reason);
        }

        assertEquals(List.of(), agreements.calls());
        assertEquals(List.of(), calls);
        assertEquals(List.of(), passwords.checks());
        assertEquals(List.of(), trail.events());
    }

    /** spec 3.3, S5-D18: the reason's rule is part of the body's shape, so it answers first, for any agreement id. */
    @Test
    void rejectByOwner_badReasonOnAnyAgreement_validationFirst() {
        storeSent(AGREEMENT, "U1", clock().minus(1, ChronoUnit.HOURS));

        for (String id : List.of(AGREEMENT, "01JAGRE0000000000000000009")) {
            AgreementContentException refused = assertThrows(AgreementContentException.class,
                    () -> service().rejectByOwner(new AgreementRejectCommand(id, 1, "Too\u202Elow"), OWNER), id);

            assertEquals("reason", refused.field());
        }
        assertEquals(List.of(), agreements.calls());
        assertEquals(List.of(), calls);
        assertEquals(List.of(), trail.events());
    }

    // ==================== E05-S5: the new draft version (spec 3.5, S5-D10, S5-D8 backstop) ====================

    /** ND-1: after a rejection the assignee opens version 2, a copy of version 1, with one history row. */
    @Test
    void openDraft_afterRejection_version2AndOneRow() {
        storeAnswered(AGREEMENT, VersionStatus.OWNER_REJECTED, AgreementStatus.DRAFTING);

        service().openDraft(new AgreementOpenDraftCommand(AGREEMENT, 0L), VIEWER);

        BrokerageAgreement stored = agreements.findById(AGREEMENT).orElseThrow();
        assertEquals(AgreementStatus.DRAFTING, stored.getStatus());
        assertEquals(1L, stored.getRowVersionOrNull());
        assertEquals(2, stored.getVersions().size());
        AgreementVersion first = stored.getVersions().get(0);
        AgreementVersion second = stored.getVersions().get(1);
        assertEquals(VersionStatus.OWNER_REJECTED, first.getStatus());
        assertEquals(VersionStatus.DRAFT, second.getStatus());
        assertEquals(2, second.getVersionNo());
        assertEquals("A1", second.getId());
        assertEquals(SALE, second.getCreatedByUserId());
        assertEquals(first.getPeriod(), second.getPeriod());
        assertEquals(CONSENT, second.getPhotoConsent());
        assertEquals(TERMS, second.getTerms());
        assertEquals(FEE, second.getFee());
        assertEquals(LEAD, second.getBasisLeadId());
        assertEquals("I1", second.getBasisIntakeId());
        assertEquals(1, trail.events().size());
        RecordingAgreementTrail.Event event = trail.events().get(0);
        assertEquals(new RecordingAgreementTrail.Event(AGREEMENT, 2, AgreementEventType.DRAFT_OPENED, SALE, event.at()),
                event);
        assertEquals(event.at(), second.getCreatedAt());
        assertEquals(List.of("findById", "update", "findById"), agreements.calls());
        assertEquals(List.of("forUpdate " + LEAD + " " + SALE, "basis " + LEAD, "account " + OWNER), calls);
    }

    /** ND-3, brokerage-agreement BR-16: only the lead's assigned Sale opens a draft; a lead not visible answers 404. */
    @Test
    void openDraft_notAssignee_forbidden() {
        storeAnswered(AGREEMENT, VersionStatus.OWNER_REJECTED, AgreementStatus.DRAFTING);

        for (StaffViewer viewer : List.of(new StaffViewer("M", Set.of("ROLE_SALES_MANAGER")),
                new StaffViewer("S2", Set.of("ROLE_ADMIN", "ROLE_SUPER_ADMIN")),
                new StaffViewer(SALE, Set.of("ROLE_SALES_MANAGER")))) {
            AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                    () -> service().openDraft(new AgreementOpenDraftCommand(AGREEMENT, 0L), viewer), viewer.toString());
            assertEquals(Reason.AGREEMENT_NOT_ASSIGNEE, refused.reason());
        }
        assertThrows(BrokerageNotFoundException.class, () -> service().openDraft(
                new AgreementOpenDraftCommand(AGREEMENT, 0L), new StaffViewer("S3", Set.of("ROLE_SALE"))));
        for (String id : List.of("a1", "01JAGRE0000000000000000009")) {
            assertThrows(BrokerageNotFoundException.class,
                    () -> service().openDraft(new AgreementOpenDraftCommand(id, 0L), VIEWER), id);
        }
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
    }

    /** ND-2: a version still waiting, a confirmed one or an open draft keeps the slot. */
    @Test
    void openDraft_pendingOrConfirmedOrDraft_notAllowed() {
        List<Runnable> stores = List.of(
                () -> storeSent(AGREEMENT, "U1", clock().minus(1, ChronoUnit.HOURS)),
                () -> storeAnswered(AGREEMENT, VersionStatus.OWNER_CONFIRMED, AgreementStatus.AWAITING_CONFIRMATION),
                () -> storeDraft("U1", AgreementStatus.DRAFTING, VersionStatus.DRAFT));

        for (Runnable store : stores) {
            store.run();
            AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                    () -> service().openDraft(new AgreementOpenDraftCommand(AGREEMENT, 0L), VIEWER));

            assertEquals(Reason.AGREEMENT_NEW_DRAFT_NOT_ALLOWED, refused.reason());
            assertEquals("A new draft can be opened only when no version is pending.", refused.getMessage());
            assertEquals(List.of(), refused.entries());
        }
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
    }

    @Test
    void openDraft_staleDataVersion_conflictWithEntry() {
        storeAnswered(AGREEMENT, VersionStatus.OWNER_REJECTED, AgreementStatus.DRAFTING);

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service().openDraft(new AgreementOpenDraftCommand(AGREEMENT, 1L), VIEWER));

        assertEquals(Reason.CONCURRENT_MODIFICATION, refused.reason());
        assertEquals(List.of(new Entry("expectedDataVersion", null)), refused.entries());
        assertEquals(0, calls.stream().filter(call -> call.startsWith("basis")).count());
        assertEquals(0, agreements.count("update"));
    }

    /** ND-3: the E05-S1 check reruns on the latest version's basis. */
    @Test
    void openDraft_stopped_notEligible() {
        storeAnswered(AGREEMENT, VersionStatus.OWNER_REJECTED, AgreementStatus.DRAFTING);
        bases.basis(LEAD, new IntakeBasisFacts("I2", "P1", "USABLE", BASIS.units(), LANDLORD, HOLDINGS));

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service().openDraft(new AgreementOpenDraftCommand(AGREEMENT, 0L), VIEWER));

        assertEquals(Reason.AGREEMENT_NOT_ELIGIBLE, refused.reason());
        assertEquals(List.of(new Entry("reasonGroups.BASIS", null)), refused.entries());
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
    }

    /**
     * ND-4, E05-S5 spec S5-D8 backstop: a lapse due and not stored yet is stored first, with its history row at its
     * deadline and no actor, then the agreement is read again and the draft opened in a second write.
     */
    @Test
    void openDraft_lapseDueNotStored_lapseStoredFirstThenDraft() {
        Instant sentAt = clock().minus(Duration.ofDays(7)).minusSeconds(1);
        storeSent(AGREEMENT, "U1", sentAt);

        service().openDraft(new AgreementOpenDraftCommand(AGREEMENT, 0L), VIEWER);

        assertEquals(List.of("findById", "update", "findById", "update"), agreements.calls());
        assertEquals(2, trail.events().size());
        assertEquals(new RecordingAgreementTrail.Event(AGREEMENT, 1, AgreementEventType.VERSION_LAPSED, null,
                sentAt.plus(Duration.ofDays(7))), trail.events().get(0));
        RecordingAgreementTrail.Event opened = trail.events().get(1);
        assertEquals(new RecordingAgreementTrail.Event(AGREEMENT, 2, AgreementEventType.DRAFT_OPENED, SALE, opened.at()),
                opened);
        BrokerageAgreement stored = agreements.findById(AGREEMENT).orElseThrow();
        assertEquals(2L, stored.getRowVersionOrNull());
        assertEquals(AgreementStatus.DRAFTING, stored.getStatus());
        assertEquals(VersionStatus.LAPSED, stored.getVersions().get(0).getStatus());
        assertEquals(VersionStatus.DRAFT, stored.getVersions().get(1).getStatus());
    }

    // ==================== E05-S5: the lapse job's store (spec S5-D8, 5.3a) ====================

    /** LP-2 (unit part): a due lapse stored with its history row at the deadline, no actor, nothing else. */
    @Test
    void storeDueLapses_due_storedWithLapseRowAtAnswerBy() {
        Instant sentAt = clock().minus(Duration.ofDays(7)).minusSeconds(1);
        storeSent(AGREEMENT, "U1", sentAt);

        int stored = service().storeDueLapses();

        assertEquals(1, stored);
        assertEquals(0, lockWaits.bounded, "a job has no limit of a command");
        BrokerageAgreement agreement = agreements.findById(AGREEMENT).orElseThrow();
        assertEquals(AgreementStatus.DRAFTING, agreement.getStatus());
        assertEquals(1L, agreement.getRowVersionOrNull());
        AgreementVersion version = agreement.getVersions().get(0);
        assertEquals(VersionStatus.LAPSED, version.getStatus());
        assertEquals(null, version.getOwnerAnswerOrNull());
        assertEquals(List.of(new RecordingAgreementTrail.Event(AGREEMENT, 1, AgreementEventType.VERSION_LAPSED, null,
                sentAt.plus(Duration.ofDays(7)))), trail.events());
        assertEquals(List.of(), trail.accesses());
        assertEquals(List.of(), calls);
    }

    /** E05-S5 spec S5-D8: an agreement answered between the selection and its load is left as it is. */
    @Test
    void storeDueLapses_answeredMeanwhile_nothingWritten() {
        storeSent(AGREEMENT, "U1", clock().minus(Duration.ofDays(7)).minusSeconds(1));
        agreements.afterNextSelection(() -> storeAnswered(AGREEMENT, VersionStatus.OWNER_CONFIRMED,
                AgreementStatus.AWAITING_CONFIRMATION));

        int stored = service().storeDueLapses();

        assertEquals(0, stored);
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
        assertEquals(VersionStatus.OWNER_CONFIRMED,
                agreements.findById(AGREEMENT).orElseThrow().getVersions().get(0).getStatus());
    }

    /** LP-3 (unit part): a lost row-version race on one agreement is skipped and the run goes on to the next. */
    @Test
    void storeDueLapses_lostRace_skippedRunGoesOn() {
        storeSent(AGREEMENT, "U1", clock().minus(Duration.ofDays(7)).minus(2, ChronoUnit.HOURS));
        storeSent(AGREEMENT_2, "U2", clock().minus(Duration.ofDays(7)).minus(1, ChronoUnit.HOURS));
        agreements.failNextUpdate(AGREEMENT, new OptimisticLockingFailureException("another run committed first"));

        int stored = service().storeDueLapses();

        assertEquals(1, stored);
        assertEquals(List.of(AGREEMENT_2), trail.events().stream().map(RecordingAgreementTrail.Event::agreementId)
                .toList());
        assertEquals(VersionStatus.AWAITING_OWNER,
                agreements.findById(AGREEMENT).orElseThrow().getVersions().get(0).getStatus());
        assertEquals(VersionStatus.LAPSED,
                agreements.findById(AGREEMENT_2).orElseThrow().getVersions().get(0).getStatus());
    }

    /**
     * E05-S6 spec S6-D5, SV-319 (2) (replaces E05-S5's "any other failure ends the run"): a runtime fault of one agreement
     * rolls that agreement back and logs one fixed ERROR line with its id and the exception's class name, never the
     * message; the run goes on to the next.
     */
    @Test
    void storeDueLapses_otherFailure_loggedAndRunGoesOn() {
        storeSent(AGREEMENT, "U1", clock().minus(Duration.ofDays(7)).minus(2, ChronoUnit.HOURS));
        storeSent(AGREEMENT_2, "U2", clock().minus(Duration.ofDays(7)).minus(1, ChronoUnit.HOURS));
        agreements.failNextUpdate(AGREEMENT, new IllegalStateException("the store refused"));
        int[] stored = new int[1];

        List<ILoggingEvent> lines = logsOf(() -> stored[0] = service().storeDueLapses());

        assertEquals(1, stored[0]);
        assertEquals(VersionStatus.AWAITING_OWNER,
                agreements.findById(AGREEMENT).orElseThrow().getVersions().get(0).getStatus());
        assertEquals(VersionStatus.LAPSED,
                agreements.findById(AGREEMENT_2).orElseThrow().getVersions().get(0).getStatus());
        assertEquals(List.of(AGREEMENT_2), trail.events().stream().map(RecordingAgreementTrail.Event::agreementId)
                .toList());
        assertEquals(AgreementEventType.VERSION_LAPSED, trail.events().getFirst().type());
        assertEquals(2, agreements.count("update"));
        assertOneFailureLine(lines, AGREEMENT);
    }

    // ==================== E05-S6: the 14-day lapse, the stored start and the failure rule (S6-D5, S6-D6) ===========

    private static final String AGREEMENT_3 = "01JAGRE0000000000000000003";

    /** LP-2 (unit part): a confirmation 14 days old lapses, stored with its row at activateBy, no actor. */
    @Test
    void storeDueLapses_confirmedPastActivateBy_storedWithRowAtActivateBy() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        Instant confirmedAt = clock().minus(Duration.ofDays(14)).minusSeconds(1);
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), confirmedAt);

        int stored = service().storeDueLapses();

        assertEquals(1, stored);
        BrokerageAgreement agreement = agreements.findById(AGREEMENT).orElseThrow();
        assertEquals(AgreementStatus.DRAFTING, agreement.getStatus());
        AgreementVersion version = agreement.getVersions().getFirst();
        assertEquals(VersionStatus.LAPSED, version.getStatus());
        assertEquals(confirmedAt, version.getOwnerAnswerOrNull().answeredAt());
        assertEquals(List.of(new RecordingAgreementTrail.Event(AGREEMENT, 1, AgreementEventType.VERSION_LAPSED, null,
                confirmedAt.plus(Duration.ofDays(14)))), trail.events());
        assertEquals(List.of(), outbox.events());
    }

    /** LP-2 (unit part): one run stores the due lapses of both branches, each row at its own deadline. */
    @Test
    void storeDueLapses_bothBranchesDue_eachStored() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        Instant sentAt = clock().minus(Duration.ofDays(7)).minusSeconds(1);
        storeSent(AGREEMENT_2, "U2", sentAt);
        Instant confirmedAt = clock().minus(Duration.ofDays(14)).minusSeconds(1);
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), confirmedAt);

        int stored = service().storeDueLapses();

        assertEquals(2, stored);
        assertEquals(List.of(
                new RecordingAgreementTrail.Event(AGREEMENT_2, 1, AgreementEventType.VERSION_LAPSED, null,
                        sentAt.plus(Duration.ofDays(7))),
                new RecordingAgreementTrail.Event(AGREEMENT, 1, AgreementEventType.VERSION_LAPSED, null,
                        confirmedAt.plus(Duration.ofDays(14)))), trail.events());
        assertEquals(List.of("dueLapseAgreementIds", "findById", "update", "dueActivationLapseAgreementIds",
                "findById", "update", "duePaperActivationLapseAgreementIds"), agreements.calls());
    }

    /**
     * E05-S11 spec S11-D8 (unit part): a version whose signed paper was recorded 14 days ago lapses through the third
     * selection, after the two others, its row dated by the record plus 14 days, without an actor.
     */
    @Test
    void storeDueLapses_onlyPaperDue_thirdSelectionStored() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        Instant recordedAt = clock().minus(Duration.ofDays(14)).minusSeconds(1);
        Instant sentAt = recordedAt.minus(1, ChronoUnit.HOURS);
        agreements.store(BrokerageAgreement.load(AGREEMENT, UNIT, "P101", "P1", TransactionType.LONG_TERM_RENT, OWNER,
                LEAD, AgreementStatus.AWAITING_CONFIRMATION, "S9", sentAt, recordedAt, 0L, List.of(
                        AgreementVersion.load("V1", 1, VersionStatus.OWNER_CONFIRMED,
                                new AgreementPeriod(today, today.plusMonths(6)), LEAD, "I1", "S9", sentAt, recordedAt,
                                CONSENT, TERMS, FEE, sentAt, null, null, PaperRecord.signed(SALE, recordedAt,
                                        RecordingStatement.VERSION, new PaperDocument(PaperDocumentType.CONTRACT,
                                                "HD-2026/031", today.minusDays(15), "Tran Thi B", "Nguyen Van A",
                                                "Director"))))));

        int stored = service().storeDueLapses();

        assertEquals(1, stored);
        assertEquals(List.of("dueLapseAgreementIds", "dueActivationLapseAgreementIds",
                "duePaperActivationLapseAgreementIds", "findById", "update"), agreements.calls());
        BrokerageAgreement agreement = agreements.findById(AGREEMENT).orElseThrow();
        assertEquals(AgreementStatus.DRAFTING, agreement.getStatus());
        AgreementVersion version = agreement.getVersions().getFirst();
        assertEquals(VersionStatus.LAPSED, version.getStatus());
        assertEquals(recordedAt, version.getPaperRecordOrNull().recordedAt());
        assertEquals(List.of(new RecordingAgreementTrail.Event(AGREEMENT, 1, AgreementEventType.VERSION_LAPSED, null,
                recordedAt.plus(Duration.ofDays(14)))), trail.events());
        assertEquals(List.of(), outbox.events());
    }

    /** LP-2 (unit part): the new draft stores a due 14-day lapse first, its row dated activateBy (spec S6-D5). */
    @Test
    void openDraft_activationLapseDueNotStored_storedFirstWithRowAtActivateBy() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        Instant confirmedAt = clock().minus(Duration.ofDays(14)).minusSeconds(1);
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), confirmedAt);
        basisOfUnit();

        service().openDraft(new AgreementOpenDraftCommand(AGREEMENT, 0L), VIEWER);

        assertEquals(List.of("findById", "update", "findById", "update"), agreements.calls());
        assertEquals(new RecordingAgreementTrail.Event(AGREEMENT, 1, AgreementEventType.VERSION_LAPSED, null,
                confirmedAt.plus(Duration.ofDays(14))), trail.events().get(0));
        assertEquals(AgreementEventType.DRAFT_OPENED, trail.events().get(1).type());
        BrokerageAgreement stored = agreements.findById(AGREEMENT).orElseThrow();
        assertEquals(VersionStatus.LAPSED, stored.getVersions().get(0).getStatus());
        assertEquals(VersionStatus.DRAFT, stored.getVersions().get(1).getStatus());
    }

    /** ST-1 (unit part): an activated version whose start has come is stored EFFECTIVE, its row at startsAt. */
    @Test
    void storeDueStarts_due_effectiveWithRowAtStartsAt() {
        LocalDate yesterday = AgreementVersion.todayInVietnam(clock()).minusDays(1);
        storeActivated(AGREEMENT, UNIT, yesterday, true);

        int stored = service().storeDueStarts();

        assertEquals(1, stored);
        assertEquals(0, lockWaits.bounded, "a job has no limit of a command");
        BrokerageAgreement agreement = agreements.findById(AGREEMENT).orElseThrow();
        assertEquals(AgreementStatus.ACTIVE, agreement.getStatus());
        assertEquals(1L, agreement.getRowVersionOrNull());
        AgreementVersion version = agreement.getVersions().getFirst();
        assertEquals(VersionStatus.EFFECTIVE, version.getStatus());
        assertEquals(MANAGER, version.getActivationOrNull().userId());
        assertEquals(List.of(new RecordingAgreementTrail.Event(AGREEMENT, 1, AgreementEventType.VERSION_STARTED, null,
                yesterday.atStartOfDay(AgreementVersion.VIETNAM).toInstant())), trail.events());
        assertEquals(List.of(), outbox.events());
        assertEquals(0, service().storeDueStarts());
    }

    @Test
    void storeDueStarts_notDueOrWithoutRecord_untouched() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeActivated(AGREEMENT, UNIT, today.plusDays(2), true);
        storeActivated(AGREEMENT_2, "U2", today.minusDays(1), false);

        int stored = service().storeDueStarts();

        assertEquals(0, stored);
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
        assertEquals(VersionStatus.ACTIVATED,
                agreements.findById(AGREEMENT_2).orElseThrow().getVersions().getFirst().getStatus());
    }

    /** ST-1 with LP-3's rule (spec S6-D5): one failing start is logged and the run goes on. */
    @Test
    void storeDueStarts_otherFailure_loggedAndRunGoesOn() {
        LocalDate yesterday = AgreementVersion.todayInVietnam(clock()).minusDays(1);
        storeActivated(AGREEMENT, UNIT, yesterday.minusDays(1), true);
        storeActivated(AGREEMENT_2, "U2", yesterday, true);
        agreements.failNextUpdate(AGREEMENT, new IllegalStateException("the store refused"));
        int[] stored = new int[1];

        List<ILoggingEvent> lines = logsOf(() -> stored[0] = service().storeDueStarts());

        assertEquals(1, stored[0]);
        assertEquals(VersionStatus.ACTIVATED,
                agreements.findById(AGREEMENT).orElseThrow().getVersions().getFirst().getStatus());
        assertEquals(VersionStatus.EFFECTIVE,
                agreements.findById(AGREEMENT_2).orElseThrow().getVersions().getFirst().getStatus());
        assertOneFailureLine(lines, AGREEMENT);
    }

    /** LP-3 (unit part): the second of three fails; the first and the third are stored, one line names the second. */
    @Test
    void storeDueLapses_secondOfThreeFails_firstAndThirdStored() {
        storeSent(AGREEMENT, "U1", clock().minus(Duration.ofDays(7)).minus(3, ChronoUnit.HOURS));
        storeSent(AGREEMENT_2, "U2", clock().minus(Duration.ofDays(7)).minus(2, ChronoUnit.HOURS));
        storeSent(AGREEMENT_3, "U3", clock().minus(Duration.ofDays(7)).minus(1, ChronoUnit.HOURS));
        agreements.failNextUpdate(AGREEMENT_2, new IllegalStateException("the store refused"));
        int[] stored = new int[1];

        List<ILoggingEvent> lines = logsOf(() -> stored[0] = service().storeDueLapses());

        assertEquals(2, stored[0]);
        for (String lapsed : List.of(AGREEMENT, AGREEMENT_3)) {
            assertEquals(VersionStatus.LAPSED,
                    agreements.findById(lapsed).orElseThrow().getVersions().get(0).getStatus(), lapsed);
            assertEquals(1, trail.events().stream().filter(event -> event.agreementId().equals(lapsed)
                    && event.type() == AgreementEventType.VERSION_LAPSED).count(), lapsed);
        }
        assertEquals(VersionStatus.AWAITING_OWNER,
                agreements.findById(AGREEMENT_2).orElseThrow().getVersions().get(0).getStatus());
        assertTrue(trail.events().stream().noneMatch(event -> event.agreementId().equals(AGREEMENT_2)));
        assertOneFailureLine(lines, AGREEMENT_2);
    }

    /** LP-3's last clause: a lost row-version race is skipped without a line, as before. */
    @Test
    void storeDueLapses_lostRace_noLogLine() {
        storeSent(AGREEMENT, "U1", clock().minus(Duration.ofDays(7)).minus(2, ChronoUnit.HOURS));
        storeSent(AGREEMENT_2, "U2", clock().minus(Duration.ofDays(7)).minus(1, ChronoUnit.HOURS));
        agreements.failNextUpdate(AGREEMENT, new OptimisticLockingFailureException("another run committed first"));
        int[] stored = new int[1];

        List<ILoggingEvent> lines = logsOf(() -> stored[0] = service().storeDueLapses());

        assertEquals(1, stored[0]);
        assertEquals(List.of(), lines);
    }

    /** The lines the service logs while the work runs. */
    private static List<ILoggingEvent> logsOf(Runnable work) {
        Logger logger = (Logger) LoggerFactory.getLogger(AgreementCommandService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            work.run();
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
        return List.copyOf(appender.list);
    }

    /** Exactly one ERROR line: the fixed code, the agreement id, the exception's class name, and never its message. */
    private static void assertOneFailureLine(List<ILoggingEvent> lines, String agreementId) {
        assertEquals(1, lines.size(), lines.toString());
        ILoggingEvent line = lines.getFirst();
        assertEquals(Level.ERROR, line.getLevel());
        String text = line.getFormattedMessage();
        assertTrue(text.contains("BROKERAGE_TRANSITION_FAILED"), text);
        assertTrue(text.contains(agreementId), text);
        assertTrue(text.contains("java.lang.IllegalStateException"), text);
        assertTrue(!text.contains("the store refused"), text);
        assertNull(line.getThrowableProxy(), text);
    }

    /**
     * Stores an ACTIVE agreement on the unit whose version 1, confirmed and activated (with its record or without, as a
     * fixture row), starts on {@code start}, row version 0.
     */
    private void storeActivated(String agreementId, String unitId, LocalDate start, boolean withRecord) {
        Instant confirmedAt = clock().minus(Duration.ofDays(3));
        Instant sentAt = confirmedAt.minus(1, ChronoUnit.HOURS);
        ActivationDecision decision = withRecord ? ActivationDecision.activated(MANAGER, confirmedAt.plusSeconds(60),
                ActivationStatement.VERSION, new SignedDocument(DOCUMENT_NUMBER, start.minusDays(30), "A", "B")) : null;
        agreements.store(BrokerageAgreement.load(agreementId, unitId, "P101", "P1", TransactionType.LONG_TERM_RENT,
                OWNER, LEAD, AgreementStatus.ACTIVE, "S9", sentAt, confirmedAt, 0L, List.of(
                        AgreementVersion.load("V" + agreementId, 1, VersionStatus.ACTIVATED,
                                new AgreementPeriod(start, start.plusMonths(6)), LEAD, "I1", "S9", sentAt, confirmedAt,
                                CONSENT, TERMS, FEE, sentAt,
                                OwnerAnswer.confirmed(OWNER, AgreementStatement.VERSION, confirmedAt), decision))));
    }

    // ==================== E05-S6: the activation (spec S6-D1 to S6-D3, S6-D12, S6-D13, 3.1) ====================

    /** A unit id of Crockford's alphabet, as the outbox event requires (spec A-2). */
    private static final String UNIT = "01JX" + "0".repeat(21) + "1";
    private static final String MANAGER = "M";
    private static final StaffViewer MANAGER_VIEWER = new StaffViewer(MANAGER, Set.of("ROLE_SALES_MANAGER"));
    private static final String DOCUMENT_NUMBER = "HDMG-2026/014";

    /** AV-1 (unit part): a start of today activates the version EFFECTIVE, with its record, history and events. */
    @Test
    void activate_independentManager_effectiveRecordHistoryEvents() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), clock().minus(1, ChronoUnit.HOURS));
        basisOfUnit();

        service().activate(activateCommand(0L, 1, ActivationStatement.VERSION, today), MANAGER_VIEWER);

        RecordingAgreementTrail.Event event = trail.events().getFirst();
        Instant now = event.at();
        assertEquals(List.of(new RecordingAgreementTrail.Event(AGREEMENT, 1, AgreementEventType.ACTIVATED, MANAGER, now)),
                trail.events());
        BrokerageAgreement stored = agreements.findById(AGREEMENT).orElseThrow();
        assertEquals(AgreementStatus.ACTIVE, stored.getStatus());
        assertEquals(1L, stored.getRowVersionOrNull());
        AgreementVersion version = stored.getVersions().getFirst();
        assertEquals(VersionStatus.EFFECTIVE, version.getStatus());
        assertEquals(ActivationDecision.activated(MANAGER, now, ActivationStatement.VERSION,
                new SignedDocument(DOCUMENT_NUMBER, today, "Nguyen Van A", "Director")), version.getActivationOrNull());
        assertEquals(List.of(UnitAdvertisingChangedEvent.now(UNIT), UnitAdvertisingChangedEvent.dueAt(UNIT,
                version.endsAt())), outbox.events());
        assertEquals(List.of(), trail.accesses());
    }

    /** AV-2 (unit part): a start ahead activates the version ACTIVATED, with events now, at the start and at the end. */
    @Test
    void activate_startAhead_activatedThreeEvents() {
        LocalDate start = AgreementVersion.todayInVietnam(clock()).plusDays(2);
        storeConfirmed(AGREEMENT, new AgreementPeriod(start, start.plusMonths(6)), clock().minus(1, ChronoUnit.HOURS));
        basisOfUnit();

        service().activate(activateCommand(0L, 1, ActivationStatement.VERSION, start.minusDays(2)), MANAGER_VIEWER);

        BrokerageAgreement stored = agreements.findById(AGREEMENT).orElseThrow();
        assertEquals(AgreementStatus.ACTIVE, stored.getStatus());
        AgreementVersion version = stored.getVersions().getFirst();
        assertEquals(VersionStatus.ACTIVATED, version.getStatus());
        assertEquals(List.of(UnitAdvertisingChangedEvent.now(UNIT),
                UnitAdvertisingChangedEvent.dueAt(UNIT, version.startsAt()),
                UnitAdvertisingChangedEvent.dueAt(UNIT, version.endsAt())), outbox.events());
    }

    /**
     * AV-3 (unit part), spec S6-D2, SV-319 (1): the lead's assignee whatever their role, and every author of versions 1
     * to n (creator, editor, sender, an editor of a copied earlier version), are not independent; nothing is written.
     */
    @Test
    void activate_assigneeOrAuthor_notIndependentNothingWritten() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), clock().minus(1, ChronoUnit.HOURS));
        basisOfUnit();
        leads.lead(LEAD, SALE, SALE, MANAGER, "C1", "E1", "X1");
        trail.recordEvent(AGREEMENT, 1, AgreementEventType.CREATED, "C1", clock());
        trail.recordEvent(AGREEMENT, 1, AgreementEventType.DRAFT_EDITED, "E1", clock());
        trail.recordEvent(AGREEMENT, 1, AgreementEventType.VERSION_SENT, "X1", clock());
        List<RecordingAgreementTrail.Event> seeded = trail.events();

        for (StaffViewer viewer : List.of(new StaffViewer(SALE, Set.of("ROLE_SALE_LEADER")),
                new StaffViewer("C1", Set.of("ROLE_SALES_MANAGER")), new StaffViewer("E1", Set.of("ROLE_SALE_LEADER")),
                new StaffViewer("X1", Set.of("ROLE_ADMIN")))) {
            AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                    () -> service().activate(activateCommand(0L, 1, ActivationStatement.VERSION, today), viewer),
                    viewer.userId());
            assertEquals(Reason.AGREEMENT_ACTIVATOR_NOT_INDEPENDENT, refused.reason());
            assertEquals(List.of(), refused.entries());
        }
        // after a reassignment to the manager, they are the assignee
        leads.lead(LEAD, MANAGER, SALE, MANAGER);
        assertEquals(Reason.AGREEMENT_ACTIVATOR_NOT_INDEPENDENT, assertThrows(AgreementRefusedException.class,
                () -> service().activate(activateCommand(0L, 1, ActivationStatement.VERSION, today), MANAGER_VIEWER))
                .reason());
        assertEquals(seeded, trail.events());
        assertNothingActivated();

        // SV-319 (1): an editor of version 1 only is an author of version 2, a copy of it
        storeCopyAwaitingActivation(today);
        leads.lead(LEAD, SALE, SALE, MANAGER, "E1");
        AgreementRefusedException copy = assertThrows(AgreementRefusedException.class, () -> service().activate(
                activateCommand(0L, 2, ActivationStatement.VERSION, today),
                new StaffViewer("E1", Set.of("ROLE_SALE_LEADER"))));
        assertEquals(Reason.AGREEMENT_ACTIVATOR_NOT_INDEPENDENT, copy.reason());
        assertNothingActivated();
    }

    @Test
    void activate_leadNotVisible_notFound() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), clock().minus(1, ChronoUnit.HOURS));
        basisOfUnit();

        assertThrows(BrokerageNotFoundException.class, () -> service().activate(
                activateCommand(0L, 1, ActivationStatement.VERSION, today), new StaffViewer("M9",
                        Set.of("ROLE_SALE_LEADER"))));
        assertThrows(BrokerageNotFoundException.class, () -> service().activate(new AgreementActivateCommand(
                "not-an-id", 0L, 1, ActivationStatement.VERSION, DOCUMENT_NUMBER, today, "Nguyen Van A", "Director",
                null), MANAGER_VIEWER));
        assertThrows(BrokerageNotFoundException.class, () -> service().activate(new AgreementActivateCommand(
                AGREEMENT_2, 0L, 1, ActivationStatement.VERSION, DOCUMENT_NUMBER, today, "Nguyen Van A", "Director",
                null), MANAGER_VIEWER));
        assertEquals(List.of(), trail.events());
        assertNothingActivated();
    }

    /** AV-4 (unit part): a version not awaiting activation, or past its 14 days, answers 409 and writes nothing. */
    @Test
    void activate_notAwaitingOrPastActivateBy_notAwaitingActivation() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        basisOfUnit();
        List<Runnable> states = List.of(
                () -> storeDraft(UNIT, AgreementStatus.DRAFTING, VersionStatus.DRAFT),
                () -> storeSent(AGREEMENT, UNIT, clock().minus(1, ChronoUnit.HOURS)),
                () -> storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)),
                        clock().minus(Duration.ofDays(14)).minusSeconds(1)),
                () -> storeDraft(UNIT, AgreementStatus.ACTIVE, VersionStatus.EFFECTIVE));
        for (int index = 0; index < states.size(); index++) {
            states.get(index).run();
            AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                    () -> service().activate(activateCommand(0L, 1, ActivationStatement.VERSION, today),
                            MANAGER_VIEWER), "case " + index);
            assertEquals(Reason.AGREEMENT_NOT_AWAITING_ACTIVATION, refused.reason(), "case " + index);
        }
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), clock().minus(1, ChronoUnit.HOURS));
        assertEquals(Reason.AGREEMENT_NOT_AWAITING_ACTIVATION, assertThrows(AgreementRefusedException.class,
                () -> service().activate(activateCommand(0L, 2, ActivationStatement.VERSION, today), MANAGER_VIEWER))
                .reason());
        assertEquals(List.of(), trail.events());
        assertNothingActivated();
    }

    @Test
    void activate_staleDataVersion_conflictWithEntry() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), clock().minus(1, ChronoUnit.HOURS));
        basisOfUnit();

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service().activate(activateCommand(1L, 1, ActivationStatement.VERSION, today), MANAGER_VIEWER));

        assertEquals(Reason.CONCURRENT_MODIFICATION, refused.reason());
        assertEquals(List.of(new Entry("expectedDataVersion", null)), refused.entries());
        assertNothingActivated();
    }

    @Test
    void activate_oldStatement_outdated() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), clock().minus(1, ChronoUnit.HOURS));
        basisOfUnit();

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service().activate(activateCommand(0L, 1, "old", today), MANAGER_VIEWER));

        assertEquals(Reason.AGREEMENT_STATEMENT_OUTDATED, refused.reason());
        assertNothingActivated();
    }

    /** US-3 AC-4 (spec S6-D1 step 9): a version whose end date has passed is not activated. */
    @Test
    void activate_periodEnded_periodEnded() {
        LocalDate ended = AgreementVersion.todayInVietnam(clock()).minusDays(2);
        storeConfirmed(AGREEMENT, new AgreementPeriod(ended.minusMonths(6), ended), clock().minus(1, ChronoUnit.HOURS));
        basisOfUnit();

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class, () -> service().activate(
                activateCommand(0L, 1, ActivationStatement.VERSION, ended), MANAGER_VIEWER));

        assertEquals(Reason.AGREEMENT_VERSION_PERIOD_ENDED, refused.reason());
        assertEquals(List.of(), refused.entries());
        assertNothingActivated();
    }

    /** AV-4 (unit part), spec S6-D1 step 10: the E05-S1 check on the version's basis, as the send runs it. */
    @Test
    void activate_stopped_notEligibleWithGroups() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), clock().minus(1, ChronoUnit.HOURS));

        bases.basis(LEAD, new IntakeBasisFacts("I2", "P1", "USABLE", List.of(new Unit(UNIT, "P101", List.of())), LANDLORD,
                HOLDINGS));
        assertEquals(List.of("reasonGroups.BASIS"), activationRefusedFields(today));
        bases.basis(LEAD, new IntakeBasisFacts("I1", "P1", "USABLE", List.of(new Unit(UNIT, "P101",
                List.of("PROPERTY_STOP"))), LANDLORD, HOLDINGS));
        assertEquals(List.of("reasonGroups.PROPERTY"), activationRefusedFields(today));
        bases.basis(LEAD, new IntakeBasisFacts("I1", "P1", "USABLE", List.of(new Unit(UNIT, "P101",
                List.of("UNIT_STOP"))), LANDLORD, HOLDINGS));
        assertEquals(List.of("reasonGroups.UNIT"), activationRefusedFields(today));
        bases.basis(LEAD, new IntakeBasisFacts("I1", "P1", "USABLE", List.of(new Unit(UNIT, "P101", List.of())), LANDLORD,
                List.of(new Holding(LANDLORD, "OWNER", "UNVERIFIED"),
                        new Holding(new OwnerIdentityFacts("USER", "C1"), "CO_OWNER", "UNVERIFIED"))));
        assertEquals(List.of("reasonGroups.OWNER"), activationRefusedFields(today));
        basisOfUnit();
        // brokerage-agreement BR-3(d): the landlord's account is a staff account
        accounts.answer(OWNER, false);
        assertEquals(List.of("reasonGroups.OWNER"), activationRefusedFields(today));
        assertNothingActivated();
    }

    /**
     * OP-6 (unit part), E05-S11 spec S11-D6: where online answers are switched off, the old body (the four document
     * values, no call time) answers 400 on ownerCalledAt before any read.
     */
    @Test
    void activate_onlineAnswersOffWithoutCallTime_calledAtEntryNoRead() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), clock().minus(1, ChronoUnit.HOURS));
        basisOfUnit();
        switches = FixedAgreementSwitches.onlineAnswersOff();

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service().activate(activateCommand(0L, 1, ActivationStatement.VERSION, today), MANAGER_VIEWER));

        assertEquals(Reason.VALIDATION_FAILED, refused.reason());
        assertEquals(List.of(new Entry("ownerCalledAt", null)), refused.entries());
        assertEquals(List.of(), agreements.calls());
        assertEquals(List.of(), calls);
        assertEquals(List.of(), trail.events());
        assertNothingActivated();
    }

    /**
     * OP-6 (unit part), E05-S11 spec S11-D6, E-19: where online answers are switched off, a version the owner confirmed
     * online (the old path) is not activated on a call: 409 AGREEMENT_PAPER_RECORD_REQUIRED, nothing written.
     */
    @Test
    void activate_onlineAnswersOffOldPath_paperRecordRequired() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), clock().minus(1, ChronoUnit.HOURS));
        basisOfUnit();
        switches = FixedAgreementSwitches.onlineAnswersOff();

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class, () -> service().activate(
                new AgreementActivateCommand(AGREEMENT, 0L, 1, PaperActivationStatement.VERSION, null, null, null, null,
                        clock().minus(10, ChronoUnit.MINUTES)), MANAGER_VIEWER));

        assertEquals(Reason.AGREEMENT_PAPER_RECORD_REQUIRED, refused.reason());
        assertEquals(409, refused.reason().status());
        assertEquals("This version has no recorded signed agreement.", refused.getMessage());
        assertEquals(List.of(), refused.entries());
        assertEquals(List.of(), trail.events());
        assertNothingActivated();
    }

    /** AV-5 (unit part), spec S6-D1 step 1: the document's rules answer before any read. */
    @Test
    void activate_badDocument_validationBeforeAnyRead() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), clock().minus(1, ChronoUnit.HOURS));

        AgreementContentException refused = assertThrows(AgreementContentException.class, () -> service().activate(
                new AgreementActivateCommand(AGREEMENT, 0L, 1, ActivationStatement.VERSION, "   ", today,
                        "Nguyen Van A", "Director", null), MANAGER_VIEWER));
        AgreementContentException future = assertThrows(AgreementContentException.class, () -> service().activate(
                activateCommand(0L, 1, ActivationStatement.VERSION, today.plusDays(2)), MANAGER_VIEWER));

        assertEquals("documentNumber", refused.field());
        assertEquals("signedOn", future.field());
        assertEquals(List.of(), agreements.calls());
        assertEquals(List.of(), calls);
        assertNothingActivated();
    }

    /**
     * EV-1 (unit part), spec S6-D12 and its named narrowing of ADR-012 decision 6: an event due later than now + 799
     * days is left out; Review Focus 5: a start at now gives no start event.
     */
    @Test
    void activationEvents_boundaries_nowStartEnd() {
        Instant now = Instant.parse("2026-11-18T03:00:00.123456Z");
        Instant start = now.plus(Duration.ofDays(1));
        Instant horizon = now.plus(Duration.ofDays(799));

        assertEquals(Duration.ofDays(799), AgreementCommandService.OUTBOX_DUE_HORIZON);
        assertEquals(List.of(UnitAdvertisingChangedEvent.now(UNIT), UnitAdvertisingChangedEvent.dueAt(UNIT, start),
                        UnitAdvertisingChangedEvent.dueAt(UNIT, horizon)),
                AgreementCommandService.activationEvents(UNIT, now, start, horizon));
        assertEquals(List.of(UnitAdvertisingChangedEvent.now(UNIT), UnitAdvertisingChangedEvent.dueAt(UNIT, start)),
                AgreementCommandService.activationEvents(UNIT, now, start, horizon.plus(1, ChronoUnit.MICROS)));
        assertEquals(List.of(UnitAdvertisingChangedEvent.now(UNIT)), AgreementCommandService.activationEvents(UNIT, now,
                horizon.plus(1, ChronoUnit.MICROS), horizon.plus(Duration.ofDays(300))));
        assertEquals(List.of(UnitAdvertisingChangedEvent.now(UNIT), UnitAdvertisingChangedEvent.dueAt(UNIT,
                        now.plus(Duration.ofDays(200)))),
                AgreementCommandService.activationEvents(UNIT, now, now, now.plus(Duration.ofDays(200))));
    }

    // ==================== E05-S9b: the old English fee names (spec S9b-D11) ====================

    /** Complete terms whose second fee still has an old English prefill name. */
    private static final VersionTerms ENGLISH_NAME_TERMS = new VersionTerms(8_000_000L,
            new TermsDeposit(DepositBasis.MONTHS, 2, null), 12, 1,
            List.of(new MandatoryFee("Điện", FeeBasis.AMOUNT, 3_500L, ChargeUnit.PER_KWH),
                    new MandatoryFee("Water", FeeBasis.PROVIDER_TARIFF, null, null)));
    private static final BrokerageFee FEE_WITHOUT_DUE_DAYS = new BrokerageFee(FEE.formulaOrNull(), null,
            FEE.renewalOrNull(), FEE.earlyLeaseEndOrNull(), FEE.protectionDaysOrNull());

    /**
     * FN-9 (brokerage-agreement BR-8, E-16): the lock names a missing part first, then the old English fee name, and
     * reads the basis, which would refuse too, only after it; nothing is written.
     */
    @Test
    void sendDraft_feeName_afterCompletenessBeforeEligibility() {
        storeEnglishNameDraft("U2", FEE_WITHOUT_DUE_DAYS);
        assertEquals(Reason.AGREEMENT_VERSION_INCOMPLETE,
                sendRefused(new AgreementSendCommand(AGREEMENT, 0L), VIEWER).reason());

        storeEnglishNameDraft("U2", FEE);
        AgreementRefusedException refused = sendRefused(new AgreementSendCommand(AGREEMENT, 0L), VIEWER);

        assertEquals(Reason.AGREEMENT_FEE_NAME_NOT_ALLOWED, refused.reason());
        assertEquals(List.of(new Entry("terms.mandatoryFees[1].name", null)), refused.entries());
        assertEquals(0, calls.stream().filter(call -> call.startsWith("basis")).count());
        assertNothingSent();
    }

    /**
     * FN-9 (brokerage-agreement BR-11, E-16), the old online path: the activation names an ended period first, then the
     * old English fee name, and reads the basis, which would refuse too, only after it; nothing is written.
     */
    @Test
    void activate_feeName_afterPeriodBeforeEligibility() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        LocalDate ended = today.minusDays(2);
        bases.basis(LEAD, new IntakeBasisFacts("I1", "P1", "USABLE", List.of(new Unit(UNIT, "P101",
                List.of("UNIT_STOP"))), LANDLORD, HOLDINGS));
        storeEnglishNameConfirmed(new AgreementPeriod(ended.minusMonths(6), ended));
        assertEquals(Reason.AGREEMENT_VERSION_PERIOD_ENDED, assertThrows(AgreementRefusedException.class,
                () -> service().activate(activateCommand(0L, 1, ActivationStatement.VERSION, ended), MANAGER_VIEWER))
                .reason());

        storeEnglishNameConfirmed(new AgreementPeriod(today, today.plusMonths(6)));
        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service().activate(activateCommand(0L, 1, ActivationStatement.VERSION, today), MANAGER_VIEWER));

        assertEquals(Reason.AGREEMENT_FEE_NAME_NOT_ALLOWED, refused.reason());
        assertEquals(List.of(new Entry("terms.mandatoryFees[1].name", null)), refused.entries());
        assertEquals(0, calls.stream().filter(call -> call.startsWith("basis")).count());
        assertEquals(List.of(), trail.events());
        assertNothingActivated();
    }

    /** Stores {@link #AGREEMENT} DRAFTING on the unit, its version 1 a DRAFT on {@link #ENGLISH_NAME_TERMS}. */
    private void storeEnglishNameDraft(String unitId, BrokerageFee fee) {
        Instant at = Instant.parse("2026-11-01T00:00:00Z");
        agreements.store(BrokerageAgreement.load(AGREEMENT, unitId, "P101", "P1", TransactionType.LONG_TERM_RENT, OWNER,
                LEAD, AgreementStatus.DRAFTING, "S9", at, at, 0L, List.of(
                        AgreementVersion.load("V1", 1, VersionStatus.DRAFT, new AgreementPeriod(START,
                                START.plusMonths(6)), LEAD, "I1", "S9", at, at, CONSENT, ENGLISH_NAME_TERMS, fee, null))));
    }

    /** Stores {@link #AGREEMENT}, its version 1 on {@link #ENGLISH_NAME_TERMS} confirmed by its owner an hour ago. */
    private void storeEnglishNameConfirmed(AgreementPeriod period) {
        Instant confirmedAt = clock().minus(1, ChronoUnit.HOURS);
        Instant sentAt = confirmedAt.minus(1, ChronoUnit.HOURS);
        agreements.store(BrokerageAgreement.load(AGREEMENT, UNIT, "P101", "P1", TransactionType.LONG_TERM_RENT, OWNER,
                LEAD, AgreementStatus.AWAITING_CONFIRMATION, "S9", sentAt, confirmedAt, 0L, List.of(
                        AgreementVersion.load("V1", 1, VersionStatus.OWNER_CONFIRMED, period, LEAD, "I1", "S9", sentAt,
                                confirmedAt, CONSENT, ENGLISH_NAME_TERMS, FEE, sentAt,
                                OwnerAnswer.confirmed(OWNER, AgreementStatement.VERSION, confirmedAt)))));
    }

    // ==================== E05-S6: the refusal of activation (spec S6-D4, 3.2) ====================

    /** RF-1 (unit part): refused with its type and trimmed note, drafting again, one row, no event, no notice. */
    @Test
    void refuseActivation_documentDiffers_refusedDraftingOneRow() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), clock().minus(1, ChronoUnit.HOURS));
        basisOfUnit();

        service().refuseActivation(new AgreementRefuseActivationCommand(AGREEMENT, 0L, 1,
                ActivationRefusalType.DOCUMENT_DIFFERS, "  Rent differs.  "), MANAGER_VIEWER);

        RecordingAgreementTrail.Event event = trail.events().getFirst();
        Instant now = event.at();
        assertEquals(List.of(new RecordingAgreementTrail.Event(AGREEMENT, 1, AgreementEventType.ACTIVATION_REFUSED,
                MANAGER, now)), trail.events());
        BrokerageAgreement stored = agreements.findById(AGREEMENT).orElseThrow();
        assertEquals(AgreementStatus.DRAFTING, stored.getStatus());
        assertEquals(1L, stored.getRowVersionOrNull());
        AgreementVersion version = stored.getVersions().getFirst();
        assertEquals(VersionStatus.ACTIVATION_REFUSED, version.getStatus());
        assertEquals(ActivationDecision.refused(MANAGER, now, ActivationRefusalType.DOCUMENT_DIFFERS, "Rent differs."),
                version.getActivationOrNull());
        assertEquals(List.of(), outbox.events());
        assertEquals(List.of(), trail.accesses());
    }

    @Test
    void refuseActivation_noteBlankOrNull_noneStored() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        basisOfUnit();
        for (String note : java.util.Arrays.asList(null, "", "   ")) {
            storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)),
                    clock().minus(1, ChronoUnit.HOURS));

            service().refuseActivation(new AgreementRefuseActivationCommand(AGREEMENT, 0L, 1,
                    ActivationRefusalType.SIGNER_NOT_OWNER, note), MANAGER_VIEWER);

            ActivationDecision decision = agreements.findById(AGREEMENT).orElseThrow().getVersions().getFirst()
                    .getActivationOrNull();
            assertEquals(ActivationRefusalType.SIGNER_NOT_OWNER, decision.refusalTypeOrNull(), String.valueOf(note));
            assertNull(decision.refusalNoteOrNull(), String.valueOf(note));
        }
    }

    /** RF-1 with AV-3 and AV-4 (unit part): the same independence, state and data-version refusals; nothing written. */
    @Test
    void refuseActivation_notIndependentOrNotAwaiting_refusedNothingWritten() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        basisOfUnit();
        leads.lead(LEAD, SALE, SALE, MANAGER, "E1");
        trail.recordEvent(AGREEMENT, 1, AgreementEventType.DRAFT_EDITED, "E1", clock());
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), clock().minus(1, ChronoUnit.HOURS));

        for (StaffViewer viewer : List.of(new StaffViewer(SALE, Set.of("ROLE_SALE_LEADER")),
                new StaffViewer("E1", Set.of("ROLE_SALE_LEADER")))) {
            assertEquals(Reason.AGREEMENT_ACTIVATOR_NOT_INDEPENDENT, assertThrows(AgreementRefusedException.class,
                    () -> service().refuseActivation(refusal(0L, 1), viewer), viewer.userId()).reason());
        }
        assertEquals(Reason.AGREEMENT_NOT_AWAITING_ACTIVATION, assertThrows(AgreementRefusedException.class,
                () -> service().refuseActivation(refusal(0L, 2), MANAGER_VIEWER)).reason());
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)),
                clock().minus(Duration.ofDays(14)).minusSeconds(1));
        assertEquals(Reason.AGREEMENT_NOT_AWAITING_ACTIVATION, assertThrows(AgreementRefusedException.class,
                () -> service().refuseActivation(refusal(0L, 1), MANAGER_VIEWER)).reason());
        storeDraft(UNIT, AgreementStatus.DRAFTING, VersionStatus.DRAFT);
        assertEquals(Reason.AGREEMENT_NOT_AWAITING_ACTIVATION, assertThrows(AgreementRefusedException.class,
                () -> service().refuseActivation(refusal(0L, 1), MANAGER_VIEWER)).reason());
        assertEquals(1, trail.events().size());
        assertNothingActivated();
    }

    @Test
    void refuseActivation_leadNotVisible_notFound() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), clock().minus(1, ChronoUnit.HOURS));
        basisOfUnit();

        assertThrows(BrokerageNotFoundException.class, () -> service().refuseActivation(refusal(0L, 1),
                new StaffViewer("M9", Set.of("ROLE_SALE_LEADER"))));

        assertEquals(List.of(), trail.events());
        assertNothingActivated();
    }

    @Test
    void refuseActivation_staleDataVersion_conflictWithEntry() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), clock().minus(1, ChronoUnit.HOURS));
        basisOfUnit();

        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service().refuseActivation(refusal(3L, 1), MANAGER_VIEWER));

        assertEquals(Reason.CONCURRENT_MODIFICATION, refused.reason());
        assertEquals(List.of(new Entry("expectedDataVersion", null)), refused.entries());
        assertEquals(List.of(), trail.events());
        assertNothingActivated();
    }

    /** RF-2 (command part): after a refusal the Sale opens version 2, a copy, with E05-S5's command unchanged. */
    @Test
    void refuseActivation_thenOpenDraft_version2Copy() {
        LocalDate today = AgreementVersion.todayInVietnam(clock());
        storeConfirmed(AGREEMENT, new AgreementPeriod(today, today.plusMonths(6)), clock().minus(1, ChronoUnit.HOURS));
        basisOfUnit();
        service().refuseActivation(refusal(0L, 1), MANAGER_VIEWER);

        service().openDraft(new AgreementOpenDraftCommand(AGREEMENT, 1L), VIEWER);

        BrokerageAgreement stored = agreements.findById(AGREEMENT).orElseThrow();
        assertEquals(AgreementStatus.DRAFTING, stored.getStatus());
        assertEquals(VersionStatus.ACTIVATION_REFUSED, stored.getVersions().get(0).getStatus());
        AgreementVersion copy = stored.getVersions().get(1);
        assertEquals(VersionStatus.DRAFT, copy.getStatus());
        assertEquals(stored.getVersions().get(0).getTerms(), copy.getTerms());
        assertEquals(stored.getVersions().get(0).getPeriod(), copy.getPeriod());
        assertNull(copy.getActivationOrNull());
        assertEquals(List.of(AgreementEventType.ACTIVATION_REFUSED, AgreementEventType.DRAFT_OPENED),
                trail.events().stream().map(RecordingAgreementTrail.Event::type).toList());
    }

    private static AgreementRefuseActivationCommand refusal(long expectedDataVersion, int versionNo) {
        return new AgreementRefuseActivationCommand(AGREEMENT, expectedDataVersion, versionNo,
                ActivationRefusalType.DOCUMENT_DIFFERS, "Rent differs.");
    }

    /** The command activating that version with the document of the fixtures, signed on that date. */
    private static AgreementActivateCommand activateCommand(long expectedDataVersion, int versionNo,
                                                            String statementVersion, LocalDate signedOn) {
        return new AgreementActivateCommand(AGREEMENT, expectedDataVersion, versionNo, statementVersion,
                "  " + DOCUMENT_NUMBER + " ", signedOn, "Nguyen Van A", " Director", null);
    }

    private List<String> activationRefusedFields(LocalDate today) {
        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class, () -> service().activate(
                activateCommand(0L, 1, ActivationStatement.VERSION, today), MANAGER_VIEWER));
        assertEquals(Reason.AGREEMENT_NOT_ELIGIBLE, refused.reason());
        return refused.entries().stream().map(Entry::field).toList();
    }

    /** The basis of {@link #LEAD}: intake I1, usable, mapping {@link #UNIT} with no reason. */
    private void basisOfUnit() {
        bases.basis(LEAD, new IntakeBasisFacts("I1", "P1", "USABLE", List.of(new Unit(UNIT, "P101", List.of())), LANDLORD,
                HOLDINGS));
    }

    /** A refused activation or refusal writes nothing: no update, no event. */
    private void assertNothingActivated() {
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), outbox.events());
    }

    /**
     * Stores the agreement on {@link #UNIT}, AWAITING_CONFIRMATION, its version 1 complete, sent an hour before
     * {@code confirmedAt} and confirmed by its owner then, row version 0.
     */
    private void storeConfirmed(String agreementId, AgreementPeriod period, Instant confirmedAt) {
        Instant sentAt = confirmedAt.minus(1, ChronoUnit.HOURS);
        agreements.store(BrokerageAgreement.load(agreementId, UNIT, "P101", "P1", TransactionType.LONG_TERM_RENT, OWNER,
                LEAD, AgreementStatus.AWAITING_CONFIRMATION, "S9", sentAt, confirmedAt, 0L, List.of(
                        AgreementVersion.load("V" + agreementId, 1, VersionStatus.OWNER_CONFIRMED, period, LEAD, "I1",
                                "S9", sentAt, confirmedAt, CONSENT, TERMS, FEE, sentAt,
                                OwnerAnswer.confirmed(OWNER, AgreementStatement.VERSION, confirmedAt)))));
    }

    /** Stores {@link #AGREEMENT} with version 1 rejected and version 2, a copy, confirmed an hour ago. */
    private void storeCopyAwaitingActivation(LocalDate start) {
        Instant confirmedAt = clock().minus(1, ChronoUnit.HOURS);
        Instant sentAt = confirmedAt.minus(1, ChronoUnit.HOURS);
        AgreementPeriod period = new AgreementPeriod(start, start.plusMonths(6));
        agreements.store(BrokerageAgreement.load(AGREEMENT, UNIT, "P101", "P1", TransactionType.LONG_TERM_RENT, OWNER,
                LEAD, AgreementStatus.AWAITING_CONFIRMATION, "S9", sentAt, confirmedAt, 0L, List.of(
                        AgreementVersion.load("V1", 1, VersionStatus.OWNER_REJECTED, period, LEAD, "I1", "S9", sentAt,
                                sentAt, CONSENT, TERMS, FEE, sentAt.minusSeconds(60),
                                OwnerAnswer.rejected(OWNER, null, sentAt)),
                        AgreementVersion.load("V2", 2, VersionStatus.OWNER_CONFIRMED, period, LEAD, "I1", "S2", sentAt,
                                confirmedAt, CONSENT, TERMS, FEE, sentAt,
                                OwnerAnswer.confirmed(OWNER, AgreementStatement.VERSION, confirmedAt)))));
    }

    /** Stores {@link #AGREEMENT} on U1 with its version 1 sent an hour ago and answered by the owner as given. */
    private void storeAnswered(String agreementId, VersionStatus versionStatus, AgreementStatus status) {
        Instant sentAt = clock().minus(2, ChronoUnit.HOURS);
        Instant answered = clock().minus(1, ChronoUnit.HOURS);
        OwnerAnswer answer = versionStatus == VersionStatus.OWNER_CONFIRMED
                ? OwnerAnswer.confirmed(OWNER, AgreementStatement.VERSION, answered)
                : OwnerAnswer.rejected(OWNER, "Too low", answered);
        agreements.store(BrokerageAgreement.load(agreementId, "U1", "P101", "P1", TransactionType.LONG_TERM_RENT, OWNER,
                LEAD, status, "S9", sentAt, answered, 0L, List.of(AgreementVersion.load("V" + agreementId, 1,
                        versionStatus, new AgreementPeriod(START, START.plusMonths(6)), LEAD, "I1", "S9", sentAt,
                        answered, CONSENT, TERMS, FEE, sentAt, answer))));
    }

    /** The command confirming version 1 of each agreement, with the current statement. */
    private static AgreementConfirmCommand confirm(String... agreementIds) {
        return items(java.util.Arrays.stream(agreementIds).map(id -> new AgreementVersionInput(id, 1))
                .toArray(AgreementVersionInput[]::new));
    }

    private static AgreementConfirmCommand items(AgreementVersionInput... versions) {
        return new AgreementConfirmCommand("secret", AgreementStatement.VERSION, List.of(versions));
    }

    /**
     * Stores an agreement of {@link #OWNER} on the unit, AWAITING_CONFIRMATION, its version 1 complete, AWAITING_OWNER and
     * sent at {@code sentAtOrNull} (never sent when null), row version 0.
     */
    private BrokerageAgreement storeSent(String agreementId, String unitId, Instant sentAtOrNull) {
        Instant at = (sentAtOrNull == null ? clock() : sentAtOrNull).minus(1, ChronoUnit.HOURS);
        Instant updated = sentAtOrNull == null ? at : sentAtOrNull;
        BrokerageAgreement agreement = BrokerageAgreement.load(agreementId, unitId, "P101", "P1",
                TransactionType.LONG_TERM_RENT, OWNER, LEAD, AgreementStatus.AWAITING_CONFIRMATION, "S9", at, updated, 0L,
                List.of(AgreementVersion.load("V" + agreementId, 1, VersionStatus.AWAITING_OWNER,
                        new AgreementPeriod(START, START.plusMonths(6)), LEAD, "I1", "S9", at, updated, CONSENT, TERMS,
                        FEE, sentAtOrNull)));
        agreements.store(agreement);
        return agreement;
    }

    /** As {@link #storeSent}, with a landlord record of that id as the landlord. */
    private void storeSentOfRecord(String agreementId, String unitId, String partyId, Instant sentAt) {
        Instant at = sentAt.minus(1, ChronoUnit.HOURS);
        agreements.store(BrokerageAgreement.load(agreementId, unitId, "P101", "P1", TransactionType.LONG_TERM_RENT,
                OwnerRef.party(partyId), LEAD, AgreementStatus.AWAITING_CONFIRMATION, "S9", at, sentAt, 0L,
                List.of(AgreementVersion.load("V" + agreementId, 1, VersionStatus.AWAITING_OWNER,
                        new AgreementPeriod(START, START.plusMonths(6)), LEAD, "I1", "S9", at, sentAt, CONSENT, TERMS,
                        FEE, sentAt)), null, null, PhotoConsentWithdrawals.NONE));
    }

    /** The service's clock, as it reads it (E05-S5 spec S5-D19). */
    private static Instant clock() {
        return AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
    }

    private enum BrokerageFeeOf { COMPLETE, WITHOUT_DUE_DAYS }

    /** Stores {@link #AGREEMENT} DRAFTING on the unit, its version 1 a DRAFT with every part of the content. */
    private BrokerageAgreement storeComplete(String unitId, BrokerageFeeOf fee) {
        Instant at = Instant.parse("2026-11-01T00:00:00Z");
        BrokerageFee policy = fee == BrokerageFeeOf.COMPLETE ? FEE : new BrokerageFee(FEE.formulaOrNull(), null,
                FEE.renewalOrNull(), FEE.earlyLeaseEndOrNull(), FEE.protectionDaysOrNull());
        BrokerageAgreement agreement = BrokerageAgreement.load(AGREEMENT, unitId, "P101", "P1",
                TransactionType.LONG_TERM_RENT, OWNER, LEAD, AgreementStatus.DRAFTING, "S9", at, at, 0L,
                List.of(AgreementVersion.load("V1", 1, VersionStatus.DRAFT, new AgreementPeriod(START, START.plusMonths(6)),
                        LEAD, "I1", "S9", at, at, CONSENT, TERMS, policy, null)));
        agreements.store(agreement);
        return agreement;
    }

    private AgreementRefusedException sendRefused(AgreementSendCommand command, StaffViewer viewer) {
        return assertThrows(AgreementRefusedException.class, () -> service().sendDraft(command, viewer));
    }

    private List<String> sendRefusedFields() {
        AgreementRefusedException refused = sendRefused(new AgreementSendCommand(AGREEMENT, 0L), VIEWER);
        assertEquals(Reason.AGREEMENT_NOT_ELIGIBLE, refused.reason());
        assertTrue(refused.entries().stream().allMatch(entry -> entry.allowedValuesOrNull() == null));
        return refused.entries().stream().map(Entry::field).toList();
    }

    /** A refused send writes nothing: no update, no history row. */
    private void assertNothingSent() {
        assertEquals(0, agreements.count("update"));
        assertEquals(List.of(), trail.events());
    }

    private List<String> refusedDraftFields(AgreementCommandService service) {
        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service.editDraft(draftCommand(0L), VIEWER));
        assertEquals(Reason.AGREEMENT_NOT_ELIGIBLE, refused.reason());
        assertTrue(refused.entries().stream().allMatch(entry -> entry.allowedValuesOrNull() == null));
        return refused.entries().stream().map(Entry::field).toList();
    }

    private static AgreementDraftCommand draftCommand(long expectedDataVersion) {
        return new AgreementDraftCommand(AGREEMENT, expectedDataVersion, "LONG_TERM_RENT", START, END, CONSENT, TERMS,
                BrokerageFee.NONE);
    }

    /** Stores agreement {@link #AGREEMENT} on the unit, its version 1 on basis L1 / I1, owner O, row version 0. */
    private BrokerageAgreement storeDraft(String unitId, AgreementStatus status, VersionStatus versionStatus) {
        Instant at = Instant.parse("2026-11-01T00:00:00Z");
        BrokerageAgreement agreement = BrokerageAgreement.load(AGREEMENT, unitId, "P101", "P1",
                TransactionType.LONG_TERM_RENT, OWNER, LEAD, status, "S9", at, at, 0L,
                List.of(AgreementVersion.load("V1", 1, versionStatus, new AgreementPeriod(START, START.plusMonths(6)),
                        LEAD, "I1", "S9", at, at)));
        agreements.store(agreement);
        return agreement;
    }

    private List<String> refusedFields(AgreementCommandService service, String unitId) {
        AgreementRefusedException refused = assertThrows(AgreementRefusedException.class,
                () -> service.create(command(unitId), VIEWER), unitId);
        assertEquals(Reason.AGREEMENT_NOT_ELIGIBLE, refused.reason());
        assertTrue(refused.entries().stream().allMatch(entry -> entry.allowedValuesOrNull() == null));
        return refused.entries().stream().map(Entry::field).toList();
    }

    private static AgreementCreateCommand command(String unitId) {
        return new AgreementCreateCommand(LEAD, unitId, "LONG_TERM_RENT", START, END);
    }

    private static IntakeBasisFacts basis(String state, Unit... units) {
        return new IntakeBasisFacts("I1", "P1", state, List.of(units), LANDLORD, HOLDINGS);
    }

    private static BrokerageAgreement stored(String id, String basisLeadId, AgreementStatus status,
                                             VersionStatus versionStatus) {
        Instant at = Instant.parse("2026-11-01T00:00:00Z");
        return BrokerageAgreement.load(id, "U1", "P101", "P1", TransactionType.LONG_TERM_RENT, OWNER, basisLeadId,
                status, "S9", at, at, 0L, List.of(AgreementVersion.load("V" + id, 1, versionStatus,
                        new AgreementPeriod(START, END), basisLeadId, "I9", "S9", at, at)));
    }
}
