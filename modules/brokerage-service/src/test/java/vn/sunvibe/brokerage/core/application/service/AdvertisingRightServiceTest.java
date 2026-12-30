package vn.sunvibe.brokerage.core.application.service;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.sunvibe.brokerage.core.application.shared.external.property.IntakeBasisFacts;
import vn.sunvibe.brokerage.core.application.shared.external.property.OwnerIdentityFacts;
import vn.sunvibe.brokerage.core.application.shared.external.property.PropertyOwnerFacts;
import vn.sunvibe.brokerage.core.application.shared.external.property.UnitBasisFacts;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingPair;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingRightView;
import vn.sunvibe.brokerage.core.application.usecase.AgreementStandingView;
import vn.sunvibe.brokerage.core.application.usecase.UnfinishedAgreementView;
import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationDecision;
import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementPeriod;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementVersion;
import vn.sunvibe.brokerage.core.domain.model.agreement.BrokerageAgreement;
import vn.sunvibe.brokerage.core.domain.model.agreement.BrokerageFee;
import vn.sunvibe.brokerage.core.domain.model.agreement.EarlyLeaseEndRefund;
import vn.sunvibe.brokerage.core.domain.model.agreement.EarlyLeaseEndType;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeFormula;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeFormulaType;
import vn.sunvibe.brokerage.core.domain.model.agreement.OwnerAnswer;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsent;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawals;
import vn.sunvibe.brokerage.core.domain.model.agreement.SignedDocument;
import vn.sunvibe.brokerage.core.domain.model.agreement.TransactionType;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionTerms;
import vn.sunvibe.brokerage.core.domain.model.owner.OwnerRef;
import vn.sunvibe.brokerage.core.testsupport.InMemoryAgreementRepository;
import vn.sunvibe.brokerage.core.testsupport.InMemoryBasisLeadAssigneePort;
import vn.sunvibe.brokerage.core.testsupport.InMemoryOwnerEligibilityPort;
import vn.sunvibe.brokerage.core.testsupport.InMemoryUnitBasisPort;
import vn.sunvibe.shared.time.AppClock;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The published, viewer-less answer for listing (brokerage-agreement BR-12, BR-13, US-4 AC-1, AC-2; listing section 7,
 * LM-16; E05-S6 spec S6-D9 to S6-D11; criteria SA-1, G2-1, LK-2, RT-2 in their unit parts; Review Focus 2, 3). The
 * service object is called without Spring, so with no transaction.
 */
class AdvertisingRightServiceTest {

    private static final String OWNER = "O";
    private static final OwnerIdentityFacts LANDLORD = new OwnerIdentityFacts("USER", OWNER);
    private static final OwnerIdentityFacts RECORD = new OwnerIdentityFacts("PARTY", "R");
    private static final String LEAD = "L1";
    private static final String A1 = "01JAGREEMENT00000000000001";
    private static final String A2 = "01JAGREEMENT00000000000002";
    private static final String A3 = "01JAGREEMENT00000000000003";
    private static final VersionTerms TERMS = new VersionTerms(8_000_000L, null, 12, 1, List.of());
    private static final BrokerageFee FEE = new BrokerageFee(FeeFormula.of(FeeFormulaType.FIXED_AMOUNT, null,
            2_000_000L, null), 7, FeeFormula.of(FeeFormulaType.NOT_CHARGED, null, null, null),
            new EarlyLeaseEndRefund(EarlyLeaseEndType.NO_REFUND, null, null), 90);

    /** The end date of every fixture, 150 days from today, runs to this midnight in Vietnam. */
    private final Instant midnightAfterTheEndDate = period().endDate().plusDays(1)
            .atStartOfDay(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant();
    private final Instant lastOfTheEndDate = midnightAfterTheEndDate.minus(1, ChronoUnit.MICROS);
    private final InMemoryAgreementRepository agreements = new InMemoryAgreementRepository();
    private final InMemoryUnitBasisPort unitBases = new InMemoryUnitBasisPort();
    private final InMemoryOwnerEligibilityPort eligibility = new InMemoryOwnerEligibilityPort().eligible(OWNER);
    private final InMemoryBasisLeadAssigneePort assignees = new InMemoryBasisLeadAssigneePort().lead(LEAD, "S");
    private final AdvertisingRightService service = new AdvertisingRightService(agreements,
            new AdvertisingRightAssembler(unitBases, eligibility), assignees);

    @Test
    void answers_more250Distinct_refusedBeforeAnyRead() {
        List<AdvertisingPair> pairs = new ArrayList<>();
        for (int index = 0; index < 251; index++) {
            pairs.add(new AdvertisingPair("U" + index, String.format("01JAGREEMENTX%013d", index)));
        }

        assertThrows(IllegalArgumentException.class, () -> service.answers(pairs, now()));

        assertEquals(List.of(), agreements.calls());
        assertEquals(List.of(), unitBases.calls());
    }

    /** Review Focus 2: 300 elements with repeats and nulls that are 250 distinct pairs are answered. */
    @Test
    void answers_repeatsAndNullsDropped_countedAfter() {
        storeInEffect(A1, "U1");
        List<AdvertisingPair> pairs = new ArrayList<>();
        pairs.add(new AdvertisingPair("U1", A1));
        for (int index = 1; index < 250; index++) {
            pairs.add(new AdvertisingPair("U" + index, String.format("01JAGREEMENTX%013d", index)));
        }
        for (int index = 0; index < 40; index++) {
            pairs.add(new AdvertisingPair("U1", A1));
        }
        for (int index = 0; index < 10; index++) {
            pairs.add(null);
        }
        assertEquals(300, pairs.size());

        List<AdvertisingRightView> answers = service.answers(pairs, now());

        assertEquals(1, answers.size());
        assertTrue(answers.getFirst().allowed());
        assertEquals(1, agreements.count("findAllById"));
    }

    /** SA-1 (unit part): an unknown agreement and a pair of another unit are left out (fail closed). */
    @Test
    void answers_unknownOrOtherUnit_leftOut() {
        storeInEffect(A1, "U1");
        storeDrafting(A2, "U2");

        List<AdvertisingRightView> answers = service.answers(List.of(new AdvertisingPair("U1", A1),
                new AdvertisingPair("U2", A2), new AdvertisingPair("U2", A1), new AdvertisingPair("U1", A3)), now());

        assertEquals(List.of(A1, A2), answers.stream().map(AdvertisingRightView::agreementId).toList());
        assertEquals(List.of("U1", "U2"), answers.stream().map(AdvertisingRightView::unitId).toList());
        assertTrue(answers.get(0).allowed());
        assertEquals(List.of("NOT_IN_EFFECT"), answers.get(1).reasonGroups());
        assertFalse(answers.get(0).ended());
    }

    /** RT-2 (unit part): an agreement not in effect is answered without any read of another module. */
    @Test
    void answers_notInEffect_noPortCall() {
        storeDrafting(A2, "U2");

        AdvertisingRightView answer = service.answers(List.of(new AdvertisingPair("U2", A2)), now()).getFirst();

        assertEquals(List.of("NOT_IN_EFFECT"), answer.reasonGroups());
        assertFalse(answer.allowed());
        assertEquals(List.of(), unitBases.calls());
        assertEquals(List.of(), eligibility.calls());
        assertEquals(List.of(), assignees.calls());
    }

    /**
     * SV-362: with the units the caller read, the same answers and no read of the units here; the properties' owners are
     * still read, only of the units whose agreement is in effect.
     */
    @Test
    void answers_unitsGiven_sameAnswersNoUnitRead() {
        storeInEffect(A1, "U1");
        storeDrafting(A2, "U2");
        List<AdvertisingPair> pairs = List.of(new AdvertisingPair("U1", A1), new AdvertisingPair("U2", A2),
                new AdvertisingPair("U1", A1), new AdvertisingPair("U9", A3));
        List<AdvertisingRightView> readHere = service.answers(pairs, now());
        int before = unitBases.calls().size();

        List<AdvertisingRightView> given = service.answers(pairs, List.of(usable("U1", "P1"), usable("U2", "P2")),
                now());

        assertEquals(List.of(true, false), given.stream().map(AdvertisingRightView::allowed).toList());
        assertEquals(readHere, given);
        assertEquals(List.of("ownersOf [P1]"), unitBases.calls().subList(before, unitBases.calls().size()));
    }

    /**
     * SV-362: a day begins between the caller's read of the units and the read of the owners here, and with it the home has
     * a second owner: the units given still say nothing of it, the owners read now do, and the agreement is refused.
     */
    @Test
    void answers_secondOwnerSinceTheUnitsWereRead_refused() {
        storeInEffect(A1, "U1");
        unitBases.owner(new PropertyOwnerFacts("P1", LANDLORD, List.of(
                new IntakeBasisFacts.Holding(LANDLORD, "OWNER", "UNVERIFIED"),
                new IntakeBasisFacts.Holding(new OwnerIdentityFacts("USER", "ANOTHER"), "OWNER", "UNVERIFIED"))));

        AdvertisingRightView answer = service.answers(List.of(new AdvertisingPair("U1", A1)),
                List.of(usable("U1", "P1")), now()).getFirst();

        assertFalse(answer.allowed());
        assertEquals(List.of("OWNER"), answer.reasonGroups());
    }

    /** SV-362: a unit that is not among those given is refused as a unit property does not know, never read again here. */
    @Test
    void answers_unitNotAmongThoseGiven_refused() {
        storeInEffect(A1, "U1");

        AdvertisingRightView answer = service.answers(List.of(new AdvertisingPair("U1", A1)),
                List.of(usable("U2", "P1")), now()).getFirst();

        assertFalse(answer.allowed());
        assertEquals(List.of(), unitBases.calls());
    }

    /** SV-362: the bound of the set answer holds with the units given, before any read. */
    @Test
    void answers_unitsGivenMore250Distinct_refusedBeforeAnyRead() {
        List<AdvertisingPair> pairs = new ArrayList<>();
        for (int index = 0; index < 251; index++) {
            pairs.add(new AdvertisingPair("U" + index, String.format("01JAGREEMENTX%013d", index)));
        }

        assertThrows(IllegalArgumentException.class, () -> service.answers(pairs, List.of(), now()));

        assertEquals(List.of(), agreements.calls());
    }

    private static UnitBasisFacts usable(String unitId, String propertyId) {
        return new UnitBasisFacts(unitId, propertyId, List.of(new UnitBasisFacts.Entry("I1", "USABLE", List.of())));
    }

    /** Review Focus 3, ADR-012 "fails closed": a failing port reaches the caller, never an allowed answer. */
    @Test
    void answers_portFails_exceptionNeverAllowed() {
        storeInEffect(A1, "U1");
        unitBases.failWith(new IllegalStateException("read 1 failed"));

        assertThrows(IllegalStateException.class, () -> service.answers(List.of(new AdvertisingPair("U1", A1)),
                now()));
    }

    /** AN-6 (brokerage-agreement BR-12): the read of auth fails; the units are given, so no other read is left to fail. */
    @Test
    void answers_accountReadFails_noAnswer() {
        storeInEffect(A1, "U1");
        eligibility.failWith(new IllegalStateException("read 4 failed"));

        IllegalStateException failed = assertThrows(IllegalStateException.class, () -> service.answers(
                List.of(new AdvertisingPair("U1", A1)), List.of(usable("U1", "P1")), now()));

        assertEquals("read 4 failed", failed.getMessage());
    }

    /** AN-6 (brokerage-agreement BR-12): the read of the owners fails; the units are given, so read 1 is not the one. */
    @Test
    void answers_ownershipReadFails_noAnswer() {
        storeInEffect(A1, "U1");
        unitBases.failWith(new IllegalStateException("read 1b failed"));

        IllegalStateException failed = assertThrows(IllegalStateException.class, () -> service.answers(
                List.of(new AdvertisingPair("U1", A1)), List.of(usable("U1", "P1")), now()));

        assertEquals("read 1b failed", failed.getMessage());
        assertEquals(List.of("ownersOf [P1]"), unitBases.calls());
    }

    /** OW-3 (brokerage-agreement BR-4): the home of a landlord record is allowed and auth is asked about accounts only. */
    @Test
    void answers_recordHome_noAccountRead() {
        storeInEffect(A1, "U1", "P1", OwnerRef.party("R"), RECORD);

        assertTrue(service.answers(List.of(new AdvertisingPair("U1", A1)), now()).getFirst().allowed());
        assertEquals(List.of(), eligibility.calls(), "one record's home");

        storeInEffect(A2, "U2", "P2", OwnerRef.user(OWNER), LANDLORD);
        assertEquals(List.of(true, true), service.answers(List.of(new AdvertisingPair("U1", A1),
                new AdvertisingPair("U2", A2)), now()).stream().map(AdvertisingRightView::allowed).toList());
        assertEquals(List.of("nonStaffAccounts [O]"), eligibility.calls(), "a record's home and an account's");
    }

    /** OW-4 (brokerage-agreement BR-4): a type this server does not know stops the home and is never asked as an account. */
    @Test
    void answers_unknownOwnerType_refusedNoAccountRead() {
        storeInEffect(A1, "U1", "P1", OwnerRef.user(OWNER), new OwnerIdentityFacts("COMPANY", OWNER));

        AdvertisingRightView answer = service.answers(List.of(new AdvertisingPair("U1", A1)), now()).getFirst();

        assertEquals(List.of(), eligibility.calls());
        assertFalse(answer.allowed());
        assertEquals(List.of("OWNER"), answer.reasonGroups());
    }

    /** G2-1 (unit part): the unfinished agreement of each unit and type; an unknown type answers empty. */
    @Test
    void unfinishedOf_unknownType_empty() {
        storeInEffect(A1, "U1");
        storeDrafting(A2, "U2");

        assertEquals(List.of(new UnfinishedAgreementView("U1", A1, "LONG_TERM_RENT"),
                        new UnfinishedAgreementView("U2", A2, "LONG_TERM_RENT")),
                service.unfinishedOf(List.of("U1", "U2", "U9"), "LONG_TERM_RENT"));
        assertEquals(List.of(), service.unfinishedOf(List.of("U1"), "SALE"));
        assertEquals(List.of(), service.unfinishedOf(List.of("U1"), null));
        assertEquals(List.of("unfinishedOf"), agreements.calls());
    }

    /** G2-1 (unit part): each agreement's unit, type, ended, and the basis lead's current assignee. */
    @Test
    void standings_endedAndCurrentAssignee() {
        storeInEffect(A1, "U1");
        storeDrafting(A2, "U2");
        agreements.store(BrokerageAgreement.load(A3, "U3", "P103", "P1", TransactionType.LONG_TERM_RENT, OWNER, "L9",
                AgreementStatus.EXPIRED, "S", now(), now(), 0L, List.of(AgreementVersion.load("V3", 1,
                        VersionStatus.EFFECTIVE, period(), "L9", "I1", "S", now(), now()))));

        List<AgreementStandingView> standings = service.standings(List.of(A1, A2, A3, "01JUNKNOWN0000000000000000"),
                now());

        assertEquals(List.of(new AgreementStandingView(A1, "U1", "LONG_TERM_RENT", false, "S"),
                new AgreementStandingView(A2, "U2", "LONG_TERM_RENT", false, "S"),
                new AgreementStandingView(A3, "U3", "LONG_TERM_RENT", true, null)), standings);
        assertEquals(List.of("assigneesOf [L1, L9]"), assignees.calls());

        assignees.lead(LEAD, "S2");
        assertEquals("S2", service.standings(List.of(A1), now()).getFirst().basisLeadAssigneeIdOrNull());
    }

    /** LK-2 (unit part), S6-D11: with no transaction the locking read throws its own exception before any read. */
    @Test
    void answerUnderShareLock_withoutTransaction_illegalStateNoRead() {
        storeInEffect(A1, "U1");

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> service.answerUnderShareLock(new AdvertisingPair("U1", A1), now()));

        assertEquals("the locking read of an agreement needs a read-write transaction", refused.getMessage());
        assertEquals(List.of(), agreements.calls());
        assertEquals(List.of(), unitBases.calls());
    }

    /**
     * IN-1 (E05-S12 spec S12-D10; brokerage-agreement BR-6, BR-12, BR-13): both forms of the set answer judge the instant
     * given, not a clock: at the last microsecond of the end date, 150 days from today, the right is on; at midnight it is
     * off and the agreement ended.
     */
    @Test
    void answers_instantGiven_judgedAtIt() {
        storeInEffect(A1, "U1");
        List<AdvertisingPair> pairs = List.of(new AdvertisingPair("U1", A1));
        List<UnitBasisFacts> units = List.of(usable("U1", "P1"));

        assertAnswer(true, service.answers(pairs, lastOfTheEndDate).getFirst());
        assertAnswer(false, service.answers(pairs, midnightAfterTheEndDate).getFirst());
        assertAnswer(true, service.answers(pairs, units, lastOfTheEndDate).getFirst());
        assertAnswer(false, service.answers(pairs, units, midnightAfterTheEndDate).getFirst());
    }

    /** IN-1 (E05-S12 spec S12-D10; brokerage-agreement BR-6): the standing ended at midnight, not a microsecond earlier. */
    @Test
    void standings_instantGiven_judgedAtIt() {
        storeInEffect(A1, "U1");

        assertFalse(service.standings(List.of(A1), lastOfTheEndDate).getFirst().ended());
        assertTrue(service.standings(List.of(A1), midnightAfterTheEndDate).getFirst().ended());
    }

    /** IN-1 (E05-S12 spec S12-D10): the locking read too, in what stands for its caller's read-write transaction. */
    @Test
    void answerUnderShareLock_instantGiven_judgedAtIt() {
        storeInEffect(A1, "U1");
        AdvertisingPair pair = new AdvertisingPair("U1", A1);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertAnswer(true, service.answerUnderShareLock(pair, lastOfTheEndDate).orElseThrow());
            assertAnswer(false, service.answerUnderShareLock(pair, midnightAfterTheEndDate).orElseThrow());
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    /** On and not ended, or off because it ended. */
    private static void assertAnswer(boolean inEffect, AdvertisingRightView answer) {
        assertEquals(inEffect ? List.of() : List.of("ENDED"), answer.reasonGroups());
        assertEquals(inEffect, answer.allowed());
        assertEquals(!inEffect, answer.ended());
    }

    /** Stores an ACTIVE agreement on the unit with its version 1 in effect now, its facts holding in the ports. */
    private void storeInEffect(String agreementId, String unitId) {
        storeInEffect(agreementId, unitId, "P1", OwnerRef.user(OWNER), LANDLORD);
    }

    /** {@link #storeInEffect(String, String)} of this landlord, on a property that property says is this owner's alone. */
    private void storeInEffect(String agreementId, String unitId, String propertyId, OwnerRef landlord,
                               OwnerIdentityFacts owner) {
        Instant confirmedAt = now().minus(Duration.ofDays(3));
        agreements.store(BrokerageAgreement.load(agreementId, unitId, "P101", propertyId, TransactionType.LONG_TERM_RENT,
                landlord, LEAD, AgreementStatus.ACTIVE, "S", confirmedAt, confirmedAt, 1L, List.of(AgreementVersion.load(
                        "V" + agreementId, 1, VersionStatus.EFFECTIVE, period(), LEAD, "I1", "S", confirmedAt,
                        confirmedAt, new PhotoConsent(true, false), TERMS, FEE, confirmedAt.minus(1, ChronoUnit.HOURS),
                        OwnerAnswer.confirmed(OWNER, AgreementStatement.VERSION, confirmedAt),
                        ActivationDecision.activated("M", confirmedAt.plusSeconds(60), ActivationStatement.VERSION,
                                new SignedDocument("HDMG-1", LocalDate.parse("2026-11-01"), "A", "B")))), null, null,
                PhotoConsentWithdrawals.NONE));
        unitBases.unit(usable(unitId, propertyId))
                .owner(new PropertyOwnerFacts(propertyId, owner, List.of(new IntakeBasisFacts.Holding(owner, "OWNER",
                        "UNVERIFIED"))));
    }

    private void storeDrafting(String agreementId, String unitId) {
        agreements.store(BrokerageAgreement.load(agreementId, unitId, "P102", "P1", TransactionType.LONG_TERM_RENT,
                OWNER, LEAD, AgreementStatus.DRAFTING, "S", now(), now(), 0L, List.of(AgreementVersion.load(
                        "V" + agreementId, 1, VersionStatus.DRAFT, period(), LEAD, "I1", "S", now(), now()))));
    }

    /** A period holding today in Vietnam. */
    private static AgreementPeriod period() {
        LocalDate today = AgreementVersion.todayInVietnam(now());
        return new AgreementPeriod(today.minusDays(30), today.plusDays(150));
    }

    private static Instant now() {
        return AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
    }
}
