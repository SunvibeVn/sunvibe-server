package vn.sunvibe.brokerage.core.domain.model.agreement;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The date on the signed agreement of a version (E05-S9b spec S9b-D3, WD-4), which a photo withdrawal is compared with:
 * that of the recorded paper, else that of the document an online version was activated against, else none.
 */
class AgreementVersionSignedOnTest {

    private static final Instant CREATED = Instant.parse("2026-12-01T03:15:00.123456Z");
    private static final Instant SENT = Instant.parse("2026-12-03T08:30:00.654321Z");
    private static final Instant ANSWERED = SENT.plus(Duration.ofHours(5));
    private static final Instant DECIDED = ANSWERED.plus(Duration.ofHours(3));
    private static final LocalDate PAPER_DATE = LocalDate.parse("2026-12-02");
    private static final LocalDate DOCUMENT_DATE = LocalDate.parse("2026-12-01");
    private static final PaperRecord SIGNED = PaperRecord.signed("S1", ANSWERED, RecordingStatement.VERSION,
            new PaperDocument(PaperDocumentType.CONTRACT, "HDMG-1", PAPER_DATE, "Nguyen Van A", "Tran B", "Giam doc"));
    private static final OwnerAnswer CONFIRMED = OwnerAnswer.confirmed("O1", AgreementStatement.VERSION, ANSWERED);

    @Test
    void signedOn_signedPaperRecord_documentDate() {
        assertEquals(PAPER_DATE, version(VersionStatus.OWNER_CONFIRMED, SENT, null, null, SIGNED).signedOnOrNull());
        assertEquals(PAPER_DATE, version(VersionStatus.EFFECTIVE, SENT, null, ActivationDecision.activatedOnPaper("M1",
                DECIDED, PaperActivationStatement.VERSION, ANSWERED.plus(Duration.ofHours(1))), SIGNED).signedOnOrNull());
    }

    @Test
    void signedOn_onlineActivation_documentDate() {
        assertEquals(DOCUMENT_DATE, version(VersionStatus.ACTIVATED, SENT, CONFIRMED, ActivationDecision.activated("M1",
                DECIDED, ActivationStatement.VERSION, new SignedDocument("HDMG-1", DOCUMENT_DATE, "A", "B")), null)
                .signedOnOrNull());
    }

    @Test
    void signedOn_notSignedRecordOrNothing_null() {
        assertNull(version(VersionStatus.OWNER_REJECTED, SENT, null, null, PaperRecord.notSigned("S1", ANSWERED, null))
                .signedOnOrNull());
        assertNull(version(VersionStatus.DRAFT, null, null, null, null).signedOnOrNull());
        assertNull(version(VersionStatus.OWNER_CONFIRMED, SENT, CONFIRMED, null, null).signedOnOrNull());
        assertNull(version(VersionStatus.ACTIVATION_REFUSED, SENT, CONFIRMED, ActivationDecision.refused("M1", DECIDED,
                ActivationRefusalType.RECORD_WRONG, null), null).signedOnOrNull());
        assertNull(version(VersionStatus.EFFECTIVE, SENT, CONFIRMED, null, null).signedOnOrNull());
    }

    private static AgreementVersion version(VersionStatus status, Instant sentAtOrNull, OwnerAnswer answerOrNull,
                                            ActivationDecision decisionOrNull, PaperRecord recordOrNull) {
        return AgreementVersion.load("V1", 1, status,
                new AgreementPeriod(LocalDate.parse("2027-01-01"), LocalDate.parse("2027-12-31")), "L1", "I1", "S1",
                CREATED, SENT, new PhotoConsent(true, true), VersionTerms.NONE, BrokerageFee.NONE, sentAtOrNull,
                answerOrNull, decisionOrNull, recordOrNull);
    }
}
