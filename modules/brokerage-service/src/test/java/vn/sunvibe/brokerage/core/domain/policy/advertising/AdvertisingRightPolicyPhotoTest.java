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
import vn.sunvibe.brokerage.core.domain.model.agreement.DepositBasis;
import vn.sunvibe.brokerage.core.domain.model.agreement.EarlyLeaseEndRefund;
import vn.sunvibe.brokerage.core.domain.model.agreement.EarlyLeaseEndType;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeFormula;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeFormulaType;
import vn.sunvibe.brokerage.core.domain.model.agreement.OwnerAnswer;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperActivationStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperDocument;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperDocumentType;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperRecord;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsent;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawalType;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawals;
import vn.sunvibe.brokerage.core.domain.model.agreement.RecordingStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.SignedDocument;
import vn.sunvibe.brokerage.core.domain.model.agreement.TermsDeposit;
import vn.sunvibe.brokerage.core.domain.model.agreement.TransactionType;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionTerms;
import vn.sunvibe.brokerage.core.domain.policy.advertising.AdvertisingRightPolicy.ConditionFacts;
import vn.sunvibe.brokerage.core.domain.policy.eligibility.EligibilityPolicy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Each photo item of the answer once the owner withdrew it (brokerage-agreement US-7 AC-3, BR-9, BR-12; E05-S9a spec
 * S9a-D4, section 3.2; AN-1 to AN-4): an item is off when its latest withdrawal came on or after the signing of the
 * version that counts, or when that version's signing date is unknown; each item on its own, and never on without the
 * right itself. Every case at a fixed {@code now}.
 */
class AdvertisingRightPolicyPhotoTest {

    private static final Instant NOW = Instant.parse("2027-03-10T03:00:00.123456Z");
    private static final Instant AFTER_START = Instant.parse("2027-04-02T03:00:00Z");
    private static final Instant CREATED = Instant.parse("2027-01-02T03:00:00Z");
    private static final Instant SENT = Instant.parse("2027-01-03T03:00:00Z");
    private static final AgreementPeriod IN_EFFECT =
            new AgreementPeriod(LocalDate.parse("2027-01-01"), LocalDate.parse("2027-12-31"));
    private static final AgreementPeriod LATER =
            new AgreementPeriod(LocalDate.parse("2027-03-05"), LocalDate.parse("2027-12-31"));
    private static final AgreementPeriod AHEAD =
            new AgreementPeriod(LocalDate.parse("2027-04-01"), LocalDate.parse("2027-12-31"));
    private static final PhotoConsent BOTH_GIVEN = new PhotoConsent(true, true);
    private static final VersionTerms TERMS = new VersionTerms(8_000_000L,
            new TermsDeposit(DepositBasis.MONTHS, 2, null), 12, 1, List.of());
    private static final BrokerageFee FEE = new BrokerageFee(FeeFormula.of(FeeFormulaType.FIXED_AMOUNT, null,
            2_000_000L, null), 7, FeeFormula.of(FeeFormulaType.NOT_CHARGED, null, null, null),
            new EarlyLeaseEndRefund(EarlyLeaseEndType.NO_REFUND, null, null), 90);
    private static final LocalDate SIGNED_ON = LocalDate.parse("2027-01-10");
    private static final ConditionFacts CLEAN = new ConditionFacts(new EligibilityPolicy.Basis("USABLE",
            List.of(new EligibilityPolicy.BasisUnit("U1", List.of()))),
            new EligibilityPolicy.Owner("O1", List.of(new EligibilityPolicy.Holding("O1", "OWNER", "UNVERIFIED")), true),
            "O1");

    /** AN-1: one row per line of spec 3.2's table; the version that counts gives both items, signed on 2027-01-10. */
    @Test
    void answer_tableOfSection32_rowByRow() {
        AgreementVersion signedJan10 = onPaper("V1", 1, VersionStatus.EFFECTIVE, IN_EFFECT, SIGNED_ON);

        assertFlags(true, true, answer(NOW, PhotoConsentWithdrawals.NONE, signedJan10), "none");
        assertFlags(false, true, answer(NOW, withdrawn(PhotoConsentWithdrawalType.INTERIOR, "2027-02-01"), signedJan10),
                "INTERIOR reported 2027-02-01");
        assertFlags(true, false, answer(NOW, withdrawn(PhotoConsentWithdrawalType.EXTERIOR, "2027-01-10"), signedJan10),
                "EXTERIOR reported the signing day");
        assertFlags(true, true, answer(NOW, withdrawn(PhotoConsentWithdrawalType.BOTH, "2027-01-05"), signedJan10),
                "BOTH reported before the signing");
        assertFlags(true, true, answer(NOW, withdrawn(PhotoConsentWithdrawalType.INTERIOR, "2027-02-01"), signedJan10,
                onPaper("V2", 2, VersionStatus.EFFECTIVE, LATER, LocalDate.parse("2027-03-01"))),
                "INTERIOR 2027-02-01, then a version signed 2027-03-01 in effect");

        AdvertisingRight stopped = AdvertisingRightPolicy.answer(agreement(AgreementStatus.SUSPENDED,
                PhotoConsentWithdrawals.NONE, signedJan10), NOW, CLEAN);
        assertFalse(stopped.allowed());
        assertFlags(false, false, stopped, "not allowed");
    }

    /** AN-2: an activated version waiting to start, signed before the report, holds the item off once it starts. */
    @Test
    void answer_activatedWaitingSignedBeforeReport_offOnceStarted() {
        PhotoConsentWithdrawals interior = withdrawn(PhotoConsentWithdrawalType.INTERIOR, "2027-03-01");
        BrokerageAgreement agreement = agreement(AgreementStatus.ACTIVE, interior,
                onPaper("V1", 1, VersionStatus.EFFECTIVE, IN_EFFECT, SIGNED_ON),
                onPaper("V2", 2, VersionStatus.ACTIVATED, AHEAD, LocalDate.parse("2027-02-03")));

        assertFlags(false, true, AdvertisingRightPolicy.answer(agreement.effectiveAt(NOW), NOW, CLEAN), "before");

        BrokerageAgreement started = agreement.effectiveAt(AFTER_START);
        assertEquals(VersionStatus.EFFECTIVE, started.getVersions().get(1).getStatus());
        AdvertisingRight after = AdvertisingRightPolicy.answer(started, AFTER_START, CLEAN);
        assertTrue(after.allowed());
        assertFlags(false, true, after, "after the start");
    }

    /** AN-3: a later version signed after the report gives the item back once it is EFFECTIVE, not before. */
    @Test
    void answer_laterVersionSignedAfterReport_onOnceEffective() {
        PhotoConsentWithdrawals interior = withdrawn(PhotoConsentWithdrawalType.INTERIOR, "2027-03-01");
        BrokerageAgreement agreement = agreement(AgreementStatus.ACTIVE, interior,
                onPaper("V1", 1, VersionStatus.EFFECTIVE, IN_EFFECT, SIGNED_ON),
                onPaper("V2", 2, VersionStatus.ACTIVATED, AHEAD, LocalDate.parse("2027-03-05")));

        assertFlags(false, true, AdvertisingRightPolicy.answer(agreement.effectiveAt(NOW), NOW, CLEAN),
                "the earlier version counts");

        AdvertisingRight after = AdvertisingRightPolicy.answer(agreement.effectiveAt(AFTER_START), AFTER_START, CLEAN);
        assertFlags(true, true, after, "the later version counts");
    }

    /**
     * AN-4: without a paper record the old activation's document gives the signed date; a version that counts with
     * neither answers a recorded item off and an item without a record on (fail closed).
     */
    @Test
    void answer_oldPathDocumentOrNoDocument_signedDateOrFailClosed() {
        AgreementVersion oldPath = AgreementVersion.load("V1", 1, VersionStatus.EFFECTIVE, IN_EFFECT, "L1", "I1", "S1",
                CREATED, SENT, BOTH_GIVEN, TERMS, FEE, SENT, confirmed(),
                ActivationDecision.activated("M1", SENT, ActivationStatement.VERSION,
                        new SignedDocument("HDMG-1", LocalDate.parse("2027-02-03"), "A", "B")));

        assertFlags(false, true, answer(NOW, withdrawn(PhotoConsentWithdrawalType.INTERIOR, "2027-02-03"), oldPath),
                "reported on the document's date");
        assertFlags(true, true, answer(NOW, withdrawn(PhotoConsentWithdrawalType.INTERIOR, "2027-02-02"), oldPath),
                "reported the day before the document's date");

        AgreementVersion noDocument = AgreementVersion.load("V1", 1, VersionStatus.EFFECTIVE, IN_EFFECT, "L1", "I1",
                "S1", CREATED, SENT, BOTH_GIVEN, TERMS, FEE, SENT, confirmed(), null);
        assertFlags(false, true, answer(NOW, withdrawn(PhotoConsentWithdrawalType.INTERIOR, "2020-01-01"), noDocument),
                "no signing date, interior recorded");
        assertFlags(true, false, answer(NOW, withdrawn(PhotoConsentWithdrawalType.EXTERIOR, "2020-01-01"), noDocument),
                "no signing date, exterior recorded");
        assertFlags(true, true, answer(NOW, PhotoConsentWithdrawals.NONE, noDocument), "no signing date, no record");
    }

    private static AdvertisingRight answer(Instant now, PhotoConsentWithdrawals withdrawals,
                                           AgreementVersion... versions) {
        return AdvertisingRightPolicy.answer(agreement(AgreementStatus.ACTIVE, withdrawals, versions), now, CLEAN);
    }

    private static void assertFlags(boolean interior, boolean exterior, AdvertisingRight right, String name) {
        assertEquals(List.of(interior, exterior), List.of(right.interiorPhotos(), right.exteriorPhotos()), name);
    }

    private static PhotoConsentWithdrawals withdrawn(PhotoConsentWithdrawalType type, String reportedOn) {
        return PhotoConsentWithdrawals.NONE.with(type, LocalDate.parse(reportedOn));
    }

    private static OwnerAnswer confirmed() {
        return OwnerAnswer.confirmed("O1", AgreementStatement.VERSION, SENT);
    }

    /** A version of the paper path: its signed paper recorded with {@code signedOn}, activated after the owner's call. */
    private static AgreementVersion onPaper(String id, int versionNo, VersionStatus status, AgreementPeriod period,
                                            LocalDate signedOn) {
        Instant recordedAt = signedOn.atStartOfDay().toInstant(java.time.ZoneOffset.UTC).plusSeconds(3_600);
        PaperRecord record = PaperRecord.signed("S1", recordedAt, RecordingStatement.VERSION,
                new PaperDocument(PaperDocumentType.CONTRACT, "HDMG-" + versionNo, signedOn, "Nguyen Van A", "Tran B",
                        "Giam doc"));
        ActivationDecision activation = ActivationDecision.activatedOnPaper("M1", recordedAt.plusSeconds(3_600),
                PaperActivationStatement.VERSION, recordedAt.plusSeconds(1_800));
        return AgreementVersion.load(id, versionNo, status, period, "L1", "I1", "S1", CREATED, recordedAt, BOTH_GIVEN,
                TERMS, FEE, SENT, null, activation, record);
    }

    private static BrokerageAgreement agreement(AgreementStatus status, PhotoConsentWithdrawals withdrawals,
                                                AgreementVersion... versions) {
        return BrokerageAgreement.load("A1", "U1", "P101", "P1", TransactionType.LONG_TERM_RENT, "O1", "L1", status,
                "S1", CREATED, CREATED, 3L, List.of(versions), null, null, withdrawals);
    }
}
