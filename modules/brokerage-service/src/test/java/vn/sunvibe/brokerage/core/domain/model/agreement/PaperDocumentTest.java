package vn.sunvibe.brokerage.core.domain.model.agreement;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import vn.sunvibe.brokerage.core.domain.exception.AgreementContentException;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The signed paper document staff record for a version (brokerage-agreement US-2 AC-1, BR-10, BR-17; E05-S11 spec S11-D3):
 * every part required, texts trimmed under the bounds and the character rule of {@link SignedDocument}, the signing date
 * from 2000-01-01 to today in Vietnam, and never a value in a text.
 */
class PaperDocumentTest {

    private static final LocalDate TODAY = LocalDate.parse("2026-12-10");
    private static final String NUMBER = "HDMG/001";
    private static final String OWNER = "Nguyen Van A";
    private static final String NAME = "Tran B";
    private static final String TITLE = "Giam doc";
    private static final String EMOJI = "😀";

    @Test
    void of_validValues_trimmedAndHidden() {
        PaperDocument document = PaperDocument.of(PaperDocumentType.CONTRACT, "  HDMG/001 ", TODAY, " Nguyen Van A ",
                "Tran B", "Giam doc", TODAY);

        assertEquals(new PaperDocument(PaperDocumentType.CONTRACT, NUMBER, TODAY, OWNER, NAME, TITLE), document);
        assertEquals(NUMBER, document.number());
        assertEquals(OWNER, document.ownerSignatoryName());
        String text = document.toString();
        assertEquals("PaperDocument[hidden]", text);
        for (String value : new String[]{NUMBER, OWNER, NAME, TITLE, TODAY.toString(), "CONTRACT"}) {
            assertFalse(text.contains(value), value);
        }
    }

    @Test
    void of_signedAfterTodayOrBefore2000_refusedOnSignedOn() {
        assertEquals("document.signedOn", refused(() -> of(NUMBER, TODAY.plusDays(1), OWNER, NAME, TITLE)));
        assertEquals("document.signedOn", refused(() -> of(NUMBER, AgreementPeriod.EARLIEST.minusDays(1), OWNER, NAME,
                TITLE)));

        assertEquals(TODAY, of(NUMBER, TODAY, OWNER, NAME, TITLE).signedOn());
        assertEquals(AgreementPeriod.EARLIEST, of(NUMBER, AgreementPeriod.EARLIEST, OWNER, NAME, TITLE).signedOn());
    }

    @Test
    void of_blankLongOrHiddenText_refusedOnItsField() {
        for (String bad : new String[]{"", "   ", "a".repeat(51), "A\u0000B", "A\u202EB"}) {
            assertEquals("document.number", refused(() -> of(bad, TODAY, OWNER, NAME, TITLE)), bad);
        }
        String tooLong = "a".repeat(99) + EMOJI;
        for (String bad : new String[]{"", "   ", tooLong, "A\u0000B", "A\u202EB"}) {
            assertEquals("document.ownerSignatoryName", refused(() -> of(NUMBER, TODAY, bad, NAME, TITLE)), bad);
            assertEquals("document.sunvibeSignatoryName", refused(() -> of(NUMBER, TODAY, OWNER, bad, TITLE)), bad);
            assertEquals("document.sunvibeSignatoryTitle", refused(() -> of(NUMBER, TODAY, OWNER, NAME, bad)), bad);
        }

        assertEquals(50, of("a".repeat(50), TODAY, OWNER, NAME, TITLE).number().length());
        String longest = "a".repeat(98) + EMOJI;
        PaperDocument document = of(NUMBER, TODAY, longest, longest, longest);
        assertEquals(100, document.ownerSignatoryName().length());
        assertEquals(100, document.sunvibeSignatoryName().length());
        assertEquals(100, document.sunvibeSignatoryTitle().length());

        assertThrowsMissingPart(() -> PaperDocument.of(null, NUMBER, TODAY, OWNER, NAME, TITLE, TODAY));
        assertThrowsMissingPart(() -> of(null, TODAY, OWNER, NAME, TITLE));
        assertThrowsMissingPart(() -> of(NUMBER, null, OWNER, NAME, TITLE));
        assertThrowsMissingPart(() -> of(NUMBER, TODAY, null, NAME, TITLE));
        assertThrowsMissingPart(() -> of(NUMBER, TODAY, OWNER, null, TITLE));
        assertThrowsMissingPart(() -> of(NUMBER, TODAY, OWNER, NAME, null));
        assertThrowsMissingPart(() -> new PaperDocument(null, NUMBER, TODAY, OWNER, NAME, TITLE));
        assertThrowsMissingPart(() -> new PaperDocument(PaperDocumentType.ANNEX, NUMBER, TODAY, OWNER, NAME, null));
    }

    private static PaperDocument of(String number, LocalDate signedOn, String owner, String name, String title) {
        return PaperDocument.of(PaperDocumentType.CONTRACT, number, signedOn, owner, name, title, TODAY);
    }

    private static String refused(Executable call) {
        return assertThrows(AgreementContentException.class, call).field();
    }

    private static void assertThrowsMissingPart(Executable call) {
        RuntimeException thrown = assertThrows(RuntimeException.class, call);
        assertTrue(thrown instanceof IllegalArgumentException || thrown instanceof NullPointerException,
                thrown.getClass().getName());
    }
}
