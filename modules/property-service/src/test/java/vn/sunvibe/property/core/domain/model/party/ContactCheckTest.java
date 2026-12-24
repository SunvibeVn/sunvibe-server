package vn.sunvibe.property.core.domain.model.party;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** The facts of a call to the landlord or a meeting with them (property-create paper-owner spec 4.4). */
class ContactCheckTest {

    private static final Instant AT = Instant.parse("2026-12-23T02:00:00Z");
    private static final Set<CheckNumber> LEAD_PHONE = Set.of(CheckNumber.LEAD_PHONE);

    @Test
    void check_callWithoutNumbers_throws() {
        refused("Numbers used is required.",
                () -> new ContactCheck(AT, CheckMethod.CALL, Set.of(), LeadSender.LANDLORD, "v1"));
    }

    @Test
    void check_inPersonWithNumbers_throws() {
        refused("A check in person has no number.",
                () -> new ContactCheck(AT, CheckMethod.IN_PERSON, LEAD_PHONE, LeadSender.LANDLORD, "v1"));
    }

    @Test
    void check_missingFact_throws() {
        refused("Contacted at is required.",
                () -> new ContactCheck(null, CheckMethod.CALL, LEAD_PHONE, LeadSender.LANDLORD, "v1"));
        refused("Check method is required.", () -> new ContactCheck(AT, null, LEAD_PHONE, LeadSender.LANDLORD, "v1"));
        refused("Numbers used is required.",
                () -> new ContactCheck(AT, CheckMethod.CALL, null, LeadSender.LANDLORD, "v1"));
        refused("Numbers used is required.",
                () -> new ContactCheck(AT, CheckMethod.IN_PERSON, null, LeadSender.LANDLORD, "v1"));
        refused("Lead sent by is required.", () -> new ContactCheck(AT, CheckMethod.CALL, LEAD_PHONE, null, "v1"));
        refused("Question version is required.",
                () -> new ContactCheck(AT, CheckMethod.CALL, LEAD_PHONE, LeadSender.LANDLORD, null));
        refused("Question version is required.",
                () -> new ContactCheck(AT, CheckMethod.CALL, LEAD_PHONE, LeadSender.LANDLORD, " "));
    }

    @Test
    void check_numbersInAnyOrder_keepTheOrderOfTheEnum() {
        Set<CheckNumber> asTyped = new LinkedHashSet<>(List.of(CheckNumber.ORIGINAL_DOCUMENT_PHONE,
                CheckNumber.LANDLORD_PHONE, CheckNumber.LEAD_PHONE));

        ContactCheck check = new ContactCheck(AT, CheckMethod.CALL, asTyped, LeadSender.LANDLORD, "v1");

        assertEquals(List.of(CheckNumber.LEAD_PHONE, CheckNumber.LANDLORD_PHONE, CheckNumber.ORIGINAL_DOCUMENT_PHONE),
                List.copyOf(check.numbersUsed()));
    }

    @Test
    void check_numbers_cannotBeChanged() {
        Set<CheckNumber> given = new LinkedHashSet<>(LEAD_PHONE);
        ContactCheck check = new ContactCheck(AT, CheckMethod.CALL, given, LeadSender.LANDLORD, "v1");

        given.add(CheckNumber.LANDLORD_PHONE);

        assertEquals(LEAD_PHONE, check.numbersUsed());
        assertThrows(UnsupportedOperationException.class, () -> check.numbersUsed().add(CheckNumber.LANDLORD_PHONE));
    }

    private static void refused(String message, Executable call) {
        assertEquals(message, assertThrows(IllegalArgumentException.class, call).getMessage());
    }
}
