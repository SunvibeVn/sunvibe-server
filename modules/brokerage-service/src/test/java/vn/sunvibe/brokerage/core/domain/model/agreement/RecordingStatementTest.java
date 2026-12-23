package vn.sunvibe.brokerage.core.domain.model.agreement;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The statement staff make when recording a signed paper document (brokerage-agreement US-2 AC-1, BR-10; E05-S11 spec
 * S11-D3, section 3.2): held by the server with its version, naming the version number and the unit's code.
 */
class RecordingStatementTest {

    private static final String AFTER_UNIT = ". Every term matches, including the period, the rent and lease conditions,"
            + " the advertising scope, the public photo permission with its scope, and the name of each fee. The owner's"
            + " signatory on the document is the owner Sunvibe recorded at the intake of this unit, as one individual. The"
            + " document holds the owner's declaration that they have the right to let the unit and to allow Sunvibe to"
            + " advertise it. The document type, number, signing date and both signatories I record are as written on the"
            + " document. I keep no copy of the document here.";

    @Test
    void text_withAndWithoutUnitCode_specTextAndVersion() {
        assertEquals("brokerage-paper-record-2026-12", RecordingStatement.VERSION);
        assertEquals("I compared the signed paper document with version 2 of this agreement for unit TD-ABCD-EFGH"
                + AFTER_UNIT, RecordingStatement.text(2, "TD-ABCD-EFGH"));
        assertEquals("I compared the signed paper document with version 2 of this agreement for this unit" + AFTER_UNIT,
                RecordingStatement.text(2, null));
    }

    /** SV-248: the code of a surveyed space may hold Vietnamese letters; staff read it as it was typed. */
    @Test
    void text_vietnameseCode_asTyped() {
        assertEquals("I compared the signed paper document with version 2 of this agreement for unit Tầng trệt"
                + AFTER_UNIT, RecordingStatement.text(2, "Tầng trệt"));
    }
}
