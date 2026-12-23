package vn.sunvibe.brokerage.core.domain.model.agreement;

import org.junit.jupiter.api.Test;
import vn.sunvibe.brokerage.core.domain.exception.AgreementContentException;

import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The paper record of a version (brokerage-agreement US-2 AC-1, AC-3, BR-10, BR-17; E05-S11 spec S11-D3): a SIGNED record
 * holds the recording statement's version and the document and no reason; a NOT_SIGNED record holds neither and an
 * optional private reason under the rule of the owner's rejection; its text names only the outcome.
 */
class PaperRecordTest {

    private static final String USER = "01JRECORDER000000000000000";
    private static final Instant AT = Instant.parse("2026-12-10T03:00:00Z");
    private static final PaperDocument DOCUMENT = new PaperDocument(PaperDocumentType.CONTRACT, "HDMG/001",
            LocalDate.parse("2026-12-09"), "Nguyen Van A", "Tran B", "Giam doc");

    @Test
    void signed_withDocumentAndStatement_noReason() {
        PaperRecord record = PaperRecord.signed(USER, AT, RecordingStatement.VERSION, DOCUMENT);

        assertEquals(new PaperRecord(PaperOutcomeType.SIGNED, USER, AT, RecordingStatement.VERSION, DOCUMENT, null),
                record);
        assertThrows(IllegalArgumentException.class, () -> PaperRecord.signed(USER, AT, RecordingStatement.VERSION, null));
        assertThrows(IllegalArgumentException.class, () -> PaperRecord.signed(USER, AT, null, DOCUMENT));
        assertThrows(IllegalArgumentException.class, () -> PaperRecord.signed(null, AT, RecordingStatement.VERSION,
                DOCUMENT));
        assertThrows(IllegalArgumentException.class, () -> PaperRecord.signed(USER, null, RecordingStatement.VERSION,
                DOCUMENT));
        assertThrows(IllegalArgumentException.class, () -> new PaperRecord(PaperOutcomeType.SIGNED, USER, AT,
                RecordingStatement.VERSION, DOCUMENT, "a reason"));
        assertThrows(IllegalArgumentException.class, () -> new PaperRecord(null, USER, AT, RecordingStatement.VERSION,
                DOCUMENT, null));
    }

    @Test
    void notSigned_withOrWithoutReason_noDocument() {
        assertEquals(new PaperRecord(PaperOutcomeType.NOT_SIGNED, USER, AT, null, null, "Owner wants a higher rent."),
                PaperRecord.notSigned(USER, AT, "  Owner wants a higher rent. "));
        assertEquals(new PaperRecord(PaperOutcomeType.NOT_SIGNED, USER, AT, null, null, null),
                PaperRecord.notSigned(USER, AT, null));

        assertThrows(IllegalArgumentException.class, () -> new PaperRecord(PaperOutcomeType.NOT_SIGNED, USER, AT, null,
                DOCUMENT, null));
        assertThrows(IllegalArgumentException.class, () -> new PaperRecord(PaperOutcomeType.NOT_SIGNED, USER, AT,
                RecordingStatement.VERSION, null, null));
    }

    @Test
    void notSigned_reasonOver500OrHidden_refusedOnReason() {
        assertEquals("reason", assertThrows(AgreementContentException.class,
                () -> PaperRecord.notSigned(USER, AT, "a".repeat(501))).field());
        assertEquals("reason", assertThrows(AgreementContentException.class,
                () -> PaperRecord.notSigned(USER, AT, "A\u202EB")).field());
        assertEquals("reason", assertThrows(AgreementContentException.class,
                () -> PaperRecord.notSigned(USER, AT, "A\u0000B")).field());

        assertNull(PaperRecord.notSigned(USER, AT, "   ").notSignedReasonOrNull());
        assertEquals(500, PaperRecord.notSigned(USER, AT, "a".repeat(500)).notSignedReasonOrNull().length());
    }

    @Test
    void toString_anyOutcome_namesOnlyTheOutcome() {
        assertEquals("PaperRecord[SIGNED]", PaperRecord.signed(USER, AT, RecordingStatement.VERSION, DOCUMENT).toString());
        assertEquals("PaperRecord[NOT_SIGNED]", PaperRecord.notSigned(USER, AT, "Owner wants a higher rent.").toString());
    }
}
