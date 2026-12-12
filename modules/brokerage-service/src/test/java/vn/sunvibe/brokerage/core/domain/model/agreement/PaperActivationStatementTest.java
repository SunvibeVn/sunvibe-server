package vn.sunvibe.brokerage.core.domain.model.agreement;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The statement an independent manager makes when activating a version recorded on paper (brokerage-agreement US-3,
 * BR-11; E05-S11 spec S11-D6, section 3.4): held by the server with its version, naming the version number.
 */
class PaperActivationStatementTest {

    @Test
    void text_versionNumber_specTextAndVersion() {
        assertEquals("brokerage-activation-2026-12", PaperActivationStatement.VERSION);
        assertEquals("I looked at the original signed document Sunvibe holds, not a photo or a copy someone sent me. I"
                + " compared it with every term of version 3 and with its record: the number, the date, both signatories,"
                + " the owner's declaration, and the public photo permission with its scope. I called the owner on the"
                + " phone number held on the lead or the intake, not a number written on the document or given by someone"
                + " else, at the time I enter, and the owner confirmed signing this document for this unit, with this rent"
                + " and this photo permission. I told the owner when advertising may start.",
                PaperActivationStatement.text(3));
    }
}
