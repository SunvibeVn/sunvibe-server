package vn.sunvibe.property.core.domain.policy.party;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import vn.sunvibe.property.core.domain.model.intake.PaperRefusalReason;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.LeadPhoneReason;
import vn.sunvibe.property.core.domain.model.party.LeadSender;
import vn.sunvibe.property.core.domain.policy.party.PaperCheckPolicy.CheckInput;
import vn.sunvibe.property.core.domain.policy.party.PaperCheckPolicy.LeadPhone;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static vn.sunvibe.property.core.domain.model.party.CheckNumber.LANDLORD_PHONE;
import static vn.sunvibe.property.core.domain.model.party.CheckNumber.LEAD_PHONE;
import static vn.sunvibe.property.core.domain.model.party.CheckNumber.ORIGINAL_DOCUMENT_PHONE;

/** property-create paper-owner spec 4.4: when a call or a meeting is enough to accept evidence on paper. */
class PaperCheckPolicyTest {

    private static final Instant NOW = Instant.parse("2026-12-24T03:00:00Z");
    private static final Instant EARLIER = NOW.minus(1, ChronoUnit.HOURS);
    private static final LeadPhone SAME = new LeadPhone(true, false, false, false, true);
    private static final LeadPhone OTHER = new LeadPhone(true, false, false, false, false);
    private static final List<String> ENOUGH = List.of();
    private static final List<String> NUMBERS = List.of("numbersUsed");

    private final List<Executable> rows = new ArrayList<>();

    private void row(String name, List<String> expected, CheckInput input, LeadPhone leadPhone) {
        rows.add(() -> assertEquals(expected, PaperCheckPolicy.violations(input, leadPhone, NOW), name));
    }

    private static CheckInput call(LeadSender sender, CheckNumber... numbers) {
        return new CheckInput(CheckMethod.CALL, EARLIER, numbers.length == 0 ? Set.of() : EnumSet.copyOf(Arrays.asList(numbers)),
                sender, true);
    }

    private static CheckInput meeting(Set<CheckNumber> numbersOrNull) {
        return new CheckInput(CheckMethod.IN_PERSON, EARLIER, numbersOrNull, LeadSender.OTHER_NOT_STAFF, true);
    }

    @Test
    void violations_eachRule() {
        row("the lead's phone alone, sent by the landlord, the record's phone too", ENOUGH, call(LeadSender.LANDLORD, LEAD_PHONE), SAME);
        row("the lead's phone alone, the record has another", NUMBERS, call(LeadSender.LANDLORD, LEAD_PHONE), OTHER);
        for (LeadSender sender : List.of(LeadSender.OTHER_NOT_STAFF, LeadSender.STAFF)) {
            for (LeadPhone phone : List.of(SAME, OTHER)) {
                row(sender + " sent the lead, its phone alone, " + phone, NUMBERS, call(sender, LEAD_PHONE), phone);
                row(sender + " sent the lead, its phone and the record's, " + phone, NUMBERS,
                        call(sender, LEAD_PHONE, LANDLORD_PHONE), phone);
            }
        }
        row("the lead's phone and the record's, sent by the landlord", ENOUGH, call(LeadSender.LANDLORD, LEAD_PHONE, LANDLORD_PHONE), OTHER);
        for (LeadSender sender : LeadSender.values()) {
            for (LeadPhone phone : List.of(SAME, OTHER)) {
                row("the document's phone alone, " + sender + " " + phone, NUMBERS, call(sender, ORIGINAL_DOCUMENT_PHONE), phone);
                row("the document's phone and the record's, " + sender + " " + phone, ENOUGH,
                        call(sender, ORIGINAL_DOCUMENT_PHONE, LANDLORD_PHONE), phone);
                row("the record's phone alone, " + sender + " " + phone, NUMBERS, call(sender, LANDLORD_PHONE), phone);
            }
        }
        row("the lead's phone does not serve, so it does not stand for the record's", NUMBERS,
                call(LeadSender.OTHER_NOT_STAFF, LEAD_PHONE, ORIGINAL_DOCUMENT_PHONE), SAME);
        row("the lead's phone serves and is the record's", ENOUGH, call(LeadSender.LANDLORD, LEAD_PHONE, ORIGINAL_DOCUMENT_PHONE), SAME);
        for (LeadPhone unusable : List.of(new LeadPhone(false, false, false, false, true), new LeadPhone(true, true, false, false, true),
                new LeadPhone(true, false, true, false, true), new LeadPhone(true, false, false, true, true))) {
            row("a lead's phone that never counts, " + unusable, NUMBERS, call(LeadSender.LANDLORD, LEAD_PHONE, LANDLORD_PHONE), unusable);
            row("the document's phone goes on counting, " + unusable, ENOUGH,
                    call(LeadSender.LANDLORD, ORIGINAL_DOCUMENT_PHONE, LANDLORD_PHONE), unusable);
        }
        row("a call without a number", NUMBERS, call(LeadSender.LANDLORD), SAME);
        row("a call without a list", NUMBERS, new CheckInput(CheckMethod.CALL, EARLIER, null, LeadSender.LANDLORD, true), SAME);
        row("a meeting", ENOUGH, meeting(null), OTHER);
        row("a meeting with an empty list", NUMBERS, meeting(Set.of()), OTHER);
        row("a meeting with a number", NUMBERS, meeting(Set.of(LANDLORD_PHONE)), OTHER);
        row("another name than the paper's", List.of("nameMatchesPaper"),
                new CheckInput(CheckMethod.IN_PERSON, EARLIER, null, LeadSender.LANDLORD, false), OTHER);
        row("now", ENOUGH, new CheckInput(CheckMethod.IN_PERSON, NOW, null, LeadSender.LANDLORD, true), OTHER);
        row("a microsecond after now", List.of("contactedAt"),
                new CheckInput(CheckMethod.IN_PERSON, NOW.plus(1, ChronoUnit.MICROS), null, LeadSender.LANDLORD, true), OTHER);
        row("everything wrong, in the order of the body", List.of("contactedAt", "numbersUsed", "nameMatchesPaper"),
                new CheckInput(CheckMethod.CALL, NOW.plusSeconds(1), Set.of(), LeadSender.STAFF, false), OTHER);

        assertAll(rows);
    }

    @Test
    void unusable_firstReason() {
        assertEquals(Optional.empty(), PaperCheckPolicy.unusable(OTHER));
        assertEquals(Optional.of(LeadPhoneReason.NO_ANSWER), PaperCheckPolicy.unusable(new LeadPhone(false, true, true, true, false)));
        assertEquals(Optional.of(LeadPhoneReason.STAFF_PHONE), PaperCheckPolicy.unusable(new LeadPhone(true, true, true, true, false)));
        assertEquals(Optional.of(LeadPhoneReason.STAFF_SENT_LEAD), PaperCheckPolicy.unusable(new LeadPhone(true, false, true, true, false)));
        assertEquals(Optional.of(LeadPhoneReason.DROPPED), PaperCheckPolicy.unusable(new LeadPhone(true, false, false, true, false)));
    }

    @Test
    void counts_fourReasons() {
        assertEquals(EnumSet.of(PaperRefusalReason.DOCUMENT_MISMATCH, PaperRefusalReason.LANDLORD_DENIED, PaperRefusalReason.OTHER_PERSON,
                PaperRefusalReason.OTHER), Arrays.stream(PaperRefusalReason.values()).filter(PaperCheckPolicy::counts)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(PaperRefusalReason.class))));
    }
}
