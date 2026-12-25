package vn.sunvibe.property.core.application.service.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;

import java.util.Arrays;
import java.util.List;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** What staff type about a landlord (property-create paper-owner spec PA-2; BR-14, BR-25, BR-26 (f)). */
class LandlordTextTest {

    /** Refused at the field, and the exception says nothing of the text. */
    private static void assertRefused(String field, UnaryOperator<String> check, String raw) {
        IntakeRefusedException refusal = assertThrows(IntakeRefusedException.class, () -> check.apply(raw), "accepted: " + raw);
        assertEquals(IntakeError.VALIDATION_FAILED, refusal.error());
        assertEquals(List.of(field), refusal.fieldErrors());
        if (raw != null && !raw.isBlank()) {
            assertFalse(String.valueOf(refusal).contains(raw.strip()), "the refusal quotes the text");
        }
    }

    @Test
    void basis_identityNumber_refused() {
        for (String number : List.of("079123456789", "079 123 456 789", "0791.2345.6789", "079\u2013123\u2013456\u2013789",
                "\uff10\uff17\uff19\uff11\uff12\uff13\uff14\uff15\uff16\uff17\uff18\uff19", "C1234567", "c12345678",
                "0791\u200b2345\u200b6789", "C123\u200b4567", "123456789", "079 123 456 789 01-02-2003",
                "01-02-2003-456789", "HS-2026-00012 079123456789")) {
            assertRefused("basis", LandlordText::basis, number);
            assertRefused("basis", LandlordText::basis, "Read " + number + " on the paper");
        }
    }

    @Test
    void basis_ordinaryNote_accepted() {
        for (String note : List.of("Checked HS-2026-00012 on 22-12-2026 10:30", "Floor 12, room 1204",
                "Called twice, 8 minutes", "Seen on 22/12/2026 and 2026-12-22 9:05", "22.12.2026 8:15, 3 rooms",
                "HS-2026-00012 HS-2026-00013", "The name fits the paper")) {
            assertEquals(note, LandlordText.basis(note));
        }
    }

    @Test
    void basis_phoneLengthOrBlank_refused() {
        for (String raw : Arrays.asList(null, "", "  ", "Called 0901 234 567", "x".repeat(2001), "a\u0000b")) {
            assertRefused("basis", LandlordText::basis, raw);
        }
        assertEquals("x".repeat(2000), LandlordText.basis(" " + "x".repeat(2000) + " "));
    }

    @Test
    void fullName_digitOrControl_refused() {
        for (String raw : Arrays.asList(null, "", " ", "A", "Nguyen Van 1", "Nguyen \uff11 Van", "Nguyen \u0663 Van",
                "Nguyen\nVan", "Nguyen\u0000Van", "Nguyen\u200bVan", "Nguyen \u202eVan", "Nguyen \ud800Van", "x".repeat(101))) {
            assertRefused("fullName", LandlordText::fullName, raw);
        }
        assertEquals("x".repeat(100), LandlordText.fullName("x".repeat(100)));
        assertEquals("An", LandlordText.fullName("An"));
        assertEquals("O\u2019Brien - Tr\u1ea7n (B)", LandlordText.fullName("O\u2019Brien - Tr\u1ea7n (B)"));
    }

    @Test
    void fullName_composedAndTrimmed() {
        assertEquals("Nguy\u1ec5n V\u0103n \u00c1nh", LandlordText.fullName("  Nguye\u0302\u0303n Va\u0306n A\u0301nh \t"));
    }

    @Test
    void fileReference_forms() {
        assertEquals("HS-2026-00012", LandlordText.fileReference("HS-2026-00012"));
        assertEquals("HS-2026-00012", LandlordText.fileReference(" HS-2026-00012 "));
        for (String raw : Arrays.asList(null, "", "hs-2026-00012", "HS-1926-00012", "HS-2026-0012", "HS-2026-000123",
                "HS-2026-00012\nx", "HS 2026 00012", "HS-2026-0001\uff12", "x HS-2026-00012")) {
            assertRefused("fileReference", LandlordText::fileReference, raw);
        }
    }

    @Test
    void phone_normalizedOrRefused() {
        assertEquals("+84901234567", LandlordText.phone("0901 234 567"));
        assertRefused("phone", LandlordText::phone, "84901234567");
        assertRefused("phone", LandlordText::phone, null);
    }
}
