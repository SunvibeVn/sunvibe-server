package vn.sunvibe.brokerage.core.domain.model.agreement;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The activation decision on the paper basis (brokerage-agreement US-3 AC-2, BR-11, BR-17; E05-S11 spec S11-D6): an
 * activation holds the statement version and exactly one of the signed document (old path) or the time of the call to
 * the owner (paper); a refusal holds neither; the call time stays out of every text.
 */
class ActivationDecisionPaperTest {

    private static final Instant AT = Instant.parse("2026-12-10T03:00:00Z");
    private static final Instant CALLED_AT = Instant.parse("2026-12-10T02:41:00Z");
    private static final SignedDocument DOCUMENT = new SignedDocument("HDMG-1", LocalDate.parse("2026-12-09"), "A", "B");

    @Test
    void activatedOnPaper_callTime_noDocument() {
        ActivationDecision decision = ActivationDecision.activatedOnPaper("M1", AT, PaperActivationStatement.VERSION,
                CALLED_AT);

        assertEquals(new ActivationDecision(ActivationDecisionType.ACTIVATED, "M1", AT, PaperActivationStatement.VERSION,
                null, null, null, CALLED_AT), decision);
        assertEquals(CALLED_AT, decision.ownerCalledAtOrNull());
        assertNull(decision.signedDocumentOrNull());
        assertNull(decision.refusalTypeOrNull());
        assertNull(ActivationDecision.activated("M1", AT, ActivationStatement.VERSION, DOCUMENT).ownerCalledAtOrNull());
        assertNull(new ActivationDecision(ActivationDecisionType.REFUSED, "M1", AT, null, null,
                ActivationRefusalType.OWNER_DENIED, null).ownerCalledAtOrNull());
    }

    @Test
    void constructor_documentAndCallTimeOrRefusedWithCallTime_illegal() {
        assertThrows(IllegalArgumentException.class, () -> new ActivationDecision(ActivationDecisionType.ACTIVATED, "M1",
                AT, PaperActivationStatement.VERSION, DOCUMENT, null, null, CALLED_AT));
        assertThrows(IllegalArgumentException.class, () -> new ActivationDecision(ActivationDecisionType.ACTIVATED, "M1",
                AT, PaperActivationStatement.VERSION, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new ActivationDecision(ActivationDecisionType.REFUSED, "M1",
                AT, null, null, ActivationRefusalType.RECORD_WRONG, null, CALLED_AT));
        assertThrows(IllegalArgumentException.class, () -> ActivationDecision.activatedOnPaper("M1", AT,
                PaperActivationStatement.VERSION, null));
        assertThrows(IllegalArgumentException.class, () -> ActivationDecision.activatedOnPaper("M1", AT, null,
                CALLED_AT));
    }

    @Test
    void toString_paperDecision_noCallTime() {
        String text = ActivationDecision.activatedOnPaper("M1", AT, PaperActivationStatement.VERSION, CALLED_AT)
                .toString();

        assertEquals("ActivationDecision[ACTIVATED]", text);
        assertFalse(text.contains(CALLED_AT.toString()), text);
        assertFalse(text.contains("2026"), text);
    }
}
