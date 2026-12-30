package vn.sunvibe.brokerage.core.domain.policy.advertising;

import org.junit.jupiter.api.Test;
import vn.sunvibe.brokerage.core.domain.model.advertising.AdvertisingRight;
import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationDecision;
import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementPeriod;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementVersion;
import vn.sunvibe.brokerage.core.domain.model.agreement.BrokerageAgreement;
import vn.sunvibe.brokerage.core.domain.model.agreement.BrokerageFee;
import vn.sunvibe.brokerage.core.domain.model.agreement.OwnerAnswer;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperActivationStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperDocument;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperDocumentType;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperRecord;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsent;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawal;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawalType;
import vn.sunvibe.brokerage.core.domain.model.agreement.RecordingStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.SignedDocument;
import vn.sunvibe.brokerage.core.domain.model.agreement.TransactionType;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionTerms;
import vn.sunvibe.brokerage.core.domain.model.agreement.WithdrawalChannel;
import vn.sunvibe.brokerage.core.domain.model.owner.OwnerRef;
import vn.sunvibe.brokerage.core.domain.policy.advertising.AdvertisingRightPolicy.ConditionFacts;
import vn.sunvibe.brokerage.core.domain.policy.eligibility.EligibilityPolicy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawalType.BOTH;
import static vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawalType.EXTERIOR;
import static vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawalType.INTERIOR;

/**
 * Each photo item answered on its own after the owner withdrew it (brokerage-agreement US-7 AC-3, US-6 AC-4; BR-9,
 * BR-12; E05-S9b spec 3.2, S9b-D4; AN-1 to AN-5): off while the version that counts was signed on or before the day the
 * withdrawal was reported. {@code now} is 2027-03-10 10:00 in Vietnam.
 */
class AdvertisingRightPolicyPhotoTest {

    private static final Instant NOW = Instant.parse("2027-03-10T03:00:00.123456Z");
    private static final Instant CREATED = Instant.parse("2027-01-05T03:00:00Z");
    private static final Instant SENT = Instant.parse("2027-01-08T03:00:00Z");
    private static final Instant RECORDED_AT = Instant.parse("2027-01-11T03:00:00Z");
    private static final LocalDate SIGNED_ON = LocalDate.parse("2027-01-10");
    private static final AgreementPeriod IN_EFFECT =
            new AgreementPeriod(LocalDate.parse("2027-01-12"), LocalDate.parse("2027-12-31"));
    private static final AgreementPeriod AHEAD =
            new AgreementPeriod(LocalDate.parse("2027-04-01"), LocalDate.parse("2027-12-31"));
    private static final Instant AHEAD_STARTS_AT = Instant.parse("2027-03-31T17:00:00Z");
    private static final PhotoConsent BOTH_GIVEN = new PhotoConsent(true, true);
    private static final ActivationDecision ON_PAPER = ActivationDecision.activatedOnPaper("M1",
            RECORDED_AT.plus(Duration.ofHours(2)), PaperActivationStatement.VERSION,
            RECORDED_AT.plus(Duration.ofHours(1)));
    private static final ConditionFacts CLEAN = facts(List.of());

    /** AN-1: the table of spec 3.2 for one version signed on 2027-01-10. */
    @Test
    void answer_recordsAgainstTheSignedDate_perItem() {
        BrokerageAgreement agreement = inEffect(BOTH_GIVEN);

        assertPhotos(true, true, agreement);
        assertPhotos(false, true, withdrawn(agreement, INTERIOR, "2027-02-01"));
        assertPhotos(true, false, withdrawn(agreement, EXTERIOR, "2027-01-10"));
        assertPhotos(true, true, withdrawn(agreement, BOTH, "2027-01-05"));
        assertPhotos(false, false, withdrawn(agreement, BOTH, "2027-01-10"));
    }

    /** AN-2 (BR-9): an activated version that waits to start and was signed before the withdrawal. */
    @Test
    void answer_pendingVersionSignedBefore_offOnceItStarts() {
        BrokerageAgreement agreement = withdrawn(agreement(AgreementStatus.ACTIVE,
                onPaper(1, VersionStatus.ACTIVATED, AHEAD, SIGNED_ON, BOTH_GIVEN)), INTERIOR, "2027-02-01");

        AdvertisingRight started = AdvertisingRightPolicy.answer(agreement.effectiveAt(AHEAD_STARTS_AT),
                AHEAD_STARTS_AT, CLEAN);

        assertTrue(started.allowed());
        assertFalse(started.interiorPhotos());
        assertTrue(started.exteriorPhotos());
    }

    /** AN-2 (BR-9): recorded while the version still awaited its activation, compared once it counts. */
    @Test
    void answer_recordWhileAwaitingConfirmation_offAfterActivation() {
        Instant activatedAt = RECORDED_AT.plus(Duration.ofHours(2));
        AgreementVersion confirmed = AgreementVersion.load("V1", 1, VersionStatus.OWNER_CONFIRMED,
                new AgreementPeriod(LocalDate.parse("2027-01-11"), LocalDate.parse("2027-12-31")), "L1", "I1", "S1",
                CREATED, RECORDED_AT, BOTH_GIVEN, VersionTerms.NONE, BrokerageFee.NONE, SENT, null, null,
                signed(SIGNED_ON));
        BrokerageAgreement recorded = withdrawn(agreement(AgreementStatus.AWAITING_CONFIRMATION, confirmed), INTERIOR,
                "2027-01-11");

        BrokerageAgreement activated = recorded.activate(1, ON_PAPER, activatedAt).effectiveAt(NOW);

        assertPhotos(false, true, activated);
    }

    /** AN-3 (US-6 AC-4), the last row of spec 3.2: the owner agreed again in a version signed after the withdrawal. */
    @Test
    void answer_laterVersionSignedAfter_onOnceEffective() {
        BrokerageAgreement agreement = withdrawn(agreement(AgreementStatus.ACTIVE,
                onPaper(1, VersionStatus.EFFECTIVE, IN_EFFECT, SIGNED_ON, BOTH_GIVEN),
                onPaper(2, VersionStatus.ACTIVATED, AHEAD, LocalDate.parse("2027-03-01"), BOTH_GIVEN)), INTERIOR,
                "2027-02-01");
        Instant justBefore = AHEAD_STARTS_AT.minus(1, ChronoUnit.MICROS);

        AdvertisingRight before = AdvertisingRightPolicy.answer(agreement.effectiveAt(justBefore), justBefore, CLEAN);
        AdvertisingRight after = AdvertisingRightPolicy.answer(agreement.effectiveAt(AHEAD_STARTS_AT), AHEAD_STARTS_AT,
                CLEAN);

        assertTrue(before.allowed());
        assertFalse(before.interiorPhotos());
        assertTrue(before.exteriorPhotos());
        assertTrue(after.allowed());
        assertTrue(after.interiorPhotos());
        assertTrue(after.exteriorPhotos());
    }

    /** AN-4: a version confirmed online holds no paper record; its activation's document date is the signed date. */
    @Test
    void answer_onlineActivationDocument_isTheSignedDate() {
        BrokerageAgreement agreement = agreement(AgreementStatus.ACTIVE, online(ActivationDecision.activated("M1",
                RECORDED_AT.plus(Duration.ofHours(2)), ActivationStatement.VERSION,
                new SignedDocument("HDMG-1", SIGNED_ON, "A", "B"))));

        assertPhotos(false, true, withdrawn(agreement, INTERIOR, "2027-01-10"));
        assertPhotos(true, true, withdrawn(agreement, INTERIOR, "2027-01-09"));
    }

    /** AN-4: no stored state; an unknown signed date answers a withdrawn item off and leaves the other alone. */
    @Test
    void answer_noDocument_recordedItemOffOtherOn() {
        BrokerageAgreement agreement = agreement(AgreementStatus.ACTIVE, online(null));

        assertPhotos(true, true, agreement);
        assertPhotos(false, true, withdrawn(agreement, INTERIOR, "2027-01-05"));
        assertPhotos(true, false, withdrawn(agreement, EXTERIOR, "2027-01-05"));
    }

    /** AN-5 (BR-12): records that alone would leave both items on never open what may not be advertised. */
    @Test
    void answer_notAllowedRecordBeforeSigning_bothOff() {
        BrokerageAgreement agreement = withdrawn(inEffect(BOTH_GIVEN), BOTH, "2027-01-05");

        AdvertisingRight stopped = AdvertisingRightPolicy.answer(agreement, NOW, facts(List.of("UNIT_STOP")));

        assertFalse(stopped.allowed());
        assertFalse(stopped.interiorPhotos());
        assertFalse(stopped.exteriorPhotos());
    }

    /** A-6: a withdrawal of an item the version never gave is kept, and the given item is still answered on. */
    @Test
    void answer_exteriorRecordOnInteriorOnlyVersion_interiorStaysOn() {
        assertPhotos(true, false, withdrawn(inEffect(new PhotoConsent(true, false)), EXTERIOR, "2027-02-01"));
    }

    private static void assertPhotos(boolean interior, boolean exterior, BrokerageAgreement agreement) {
        AdvertisingRight right = AdvertisingRightPolicy.answer(agreement, NOW, CLEAN);

        assertTrue(right.allowed());
        assertEquals(List.of(interior, exterior), List.of(right.interiorPhotos(), right.exteriorPhotos()));
    }

    private static BrokerageAgreement withdrawn(BrokerageAgreement agreement, PhotoConsentWithdrawalType type,
                                                String reportedOn) {
        return agreement.recordPhotoConsentWithdrawal(new PhotoConsentWithdrawal(type, LocalDate.parse(reportedOn),
                WithdrawalChannel.PHONE_CALL, "The owner called.", "S1", RECORDED_AT), RECORDED_AT);
    }

    private static ConditionFacts facts(List<String> unitReasons) {
        return new ConditionFacts(new EligibilityPolicy.Basis("USABLE",
                List.of(new EligibilityPolicy.BasisUnit("U1", unitReasons))), new EligibilityPolicy.Owner(
                OwnerRef.user("O1"), List.of(new EligibilityPolicy.Holding(OwnerRef.user("O1"), "OWNER", "UNVERIFIED")),
                true), OwnerRef.user("O1"));
    }

    private static BrokerageAgreement inEffect(PhotoConsent consent) {
        return agreement(AgreementStatus.ACTIVE, onPaper(1, VersionStatus.EFFECTIVE, IN_EFFECT, SIGNED_ON, consent));
    }

    private static BrokerageAgreement agreement(AgreementStatus status, AgreementVersion... versions) {
        return BrokerageAgreement.load("A1", "U1", "P101", "P1", TransactionType.LONG_TERM_RENT, "O1", "L1", status,
                "S1", CREATED, CREATED, 3L, List.of(versions));
    }

    private static AgreementVersion onPaper(int versionNo, VersionStatus status, AgreementPeriod period,
                                            LocalDate signedOn, PhotoConsent consent) {
        return AgreementVersion.load("V" + versionNo, versionNo, status, period, "L1", "I1", "S1", CREATED, CREATED,
                consent, VersionTerms.NONE, BrokerageFee.NONE, SENT, null, ON_PAPER, signed(signedOn));
    }

    private static AgreementVersion online(ActivationDecision activationOrNull) {
        return AgreementVersion.load("V1", 1, VersionStatus.EFFECTIVE, IN_EFFECT, "L1", "I1", "S1", CREATED, CREATED,
                BOTH_GIVEN, VersionTerms.NONE, BrokerageFee.NONE, SENT,
                OwnerAnswer.confirmed("O1", AgreementStatement.VERSION, RECORDED_AT), activationOrNull);
    }

    private static PaperRecord signed(LocalDate signedOn) {
        return PaperRecord.signed("S1", RECORDED_AT, RecordingStatement.VERSION, new PaperDocument(
                PaperDocumentType.CONTRACT, "HDMG-1", signedOn, "Nguyen Van A", "Tran B", "Giam doc"));
    }
}
