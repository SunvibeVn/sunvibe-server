package vn.sunvibe.property.core.domain.policy.intake;

import vn.sunvibe.property.core.domain.model.intake.OldConfirmationAnswer;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationReply;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.LeadSender;
import vn.sunvibe.property.core.domain.policy.party.PaperCheckPolicy;
import vn.sunvibe.property.core.domain.policy.party.PaperCheckPolicy.LeadPhone;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Which call or meeting is enough for what a landlord on paper says about the confirmations that accounts gave before
 * (property-create paper-owner spec 4.7, PL-49). A yes takes something away from those accounts, so it asks for more than a no; a
 * doubt has no call. Whose account it was is no part of it: nobody's word takes the place of the meeting that a check asks for.
 */
public final class OldConfirmationPolicy {

    /** The version of the questions a checker asks; it is stored with the answer. */
    public static final String QUESTION_VERSION = "old-confirmations-2027-01";

    /** The sender of a lead that the landlord was not asked about; the other values are those of {@link LeadSender}. */
    private static final String NOT_ASKED = "NOT_ASKED";
    private static final Duration LONGEST_AGO = Duration.ofHours(24);

    private OldConfirmationPolicy() {
    }

    /**
     * What the checker states.
     *
     * @param numbersUsedOrNull the numbers called; null when the body names none, as a meeting and a doubt have to
     * @param leadSentBy        a name of {@link LeadSender}, or {@code NOT_ASKED}
     */
    public record AnswerInput(OldConfirmationReply answer, CheckMethod methodOrNull, Instant contactedAtOrNull,
                              Set<CheckNumber> numbersUsedOrNull, String leadSentBy) {
    }

    /**
     * The fields that the answer lacks or that do not belong to it, in the order of the body: a doubt has no call and nobody who
     * could have named another sender, and a yes comes with the sender. Which numbers a call needs is a question of
     * {@link #violations}.
     */
    public static List<String> misfits(AnswerInput input) {
        boolean doubt = input.answer() == OldConfirmationReply.IN_DOUBT;
        Map<String, Object> ofACall = new LinkedHashMap<>();
        ofACall.put("method", input.methodOrNull());
        ofACall.put("contactedAt", input.contactedAtOrNull());
        List<String> fields = new ArrayList<>(ofACall.entrySet().stream()
                .filter(field -> doubt != (field.getValue() == null)).map(Map.Entry::getKey).toList());
        if (doubt && input.numbersUsedOrNull() != null) {
            fields.add("numbersUsed");
        }
        boolean notAsked = NOT_ASKED.equals(input.leadSentBy());
        if (doubt ? !notAsked && !LeadSender.STAFF.name().equals(input.leadSentBy())
                : notAsked && input.answer() == OldConfirmationReply.AGREED) {
            fields.add("leadSentBy");
        }
        return List.copyOf(fields);
    }

    /**
     * What the call for a yes has to come after: the latest of everything that may have changed what the landlord would say. No
     * account moves it by trying again, or one that repeats its try could keep the answer from ever being stored.
     *
     * @param ofLead                every proof of the lead
     * @param answers               every answer stored on the lead
     * @param staffWithdrewAtOrNull the last withdrawal that staff recorded on the lead
     * @param landlordStopAtOrNull  when the landlord of the evidence last stopped everything
     */
    public static Instant callAfterOrNull(List<OwnerProof> ofLead, List<OldConfirmationAnswer> answers,
                                          Instant staffWithdrewAtOrNull, Instant landlordStopAtOrNull) {
        Stream<Instant> confirmed = ofLead.stream().filter(proof -> !proof.isPaper()).map(OwnerProof::getConfirmedAt);
        Stream<Instant> undone = answers.stream().filter(answer -> answer.answer() != OldConfirmationReply.AGREED)
                .map(answer -> answer.contactedAtOrNull() == null ? answer.recordedAt() : answer.contactedAtOrNull());
        Stream<Instant> latestYes = AccountConfirmationPolicy.latestYes(ofLead, answers).map(OldConfirmationAnswer::recordedAt)
                .stream();
        Stream<Instant> others = Stream.of(staffWithdrewAtOrNull, landlordStopAtOrNull,
                AccountConfirmationPolicy.personDoubtedAtOrNull(ofLead));
        return Stream.of(confirmed, undone, latestYes, others).flatMap(times -> times).filter(Objects::nonNull)
                .max(Comparator.naturalOrder()).orElse(null);
    }

    /**
     * The fields that keep the call or the meeting from being enough for a yes or a no, in the order of the body; empty when it is
     * enough. A no narrows what staff may do, so it needs a call of the last day and nothing else.
     *
     * @param callAfterOrNull what the call for a yes has to come after
     * @param managerChecked  a manager had checked an account of the lead, so a yes needs a meeting
     */
    public static List<String> violations(AnswerInput input, LeadPhone leadPhone, Instant now, Instant callAfterOrNull,
                                          boolean managerChecked) {
        boolean yes = input.answer() == OldConfirmationReply.AGREED;
        boolean call = input.methodOrNull() == CheckMethod.CALL;
        List<String> fields = new ArrayList<>();
        if (yes && managerChecked && call) {
            fields.add("method");
        }
        Instant contactedAt = input.contactedAtOrNull();
        if (contactedAt.isAfter(now) || contactedAt.isBefore(now.minus(LONGEST_AGO))
                || yes && callAfterOrNull != null && !contactedAt.isAfter(callAfterOrNull)) {
            fields.add("contactedAt");
        }
        if (!numbersAreEnough(input, leadPhone) && !restsOnUnknownPhone(input, leadPhone)) {
            fields.add("numbersUsed");
        }
        return List.copyOf(fields);
    }

    /** A yes by a call that only the lead's phone could carry, while nobody can say anything about that phone: no field is wrong. */
    public static boolean restsOnUnknownPhone(AnswerInput input, LeadPhone leadPhone) {
        return input.answer() == OldConfirmationReply.AGREED && !leadPhone.answered() && sentByLandlord(input)
                && input.numbersUsedOrNull() != null && input.numbersUsedOrNull().contains(CheckNumber.LEAD_PHONE)
                && !input.numbersUsedOrNull().contains(CheckNumber.ORIGINAL_DOCUMENT_PHONE);
    }

    /** A meeting takes no list of numbers. The contact is not what is asked about, so the record's own phone is not needed. */
    private static boolean numbersAreEnough(AnswerInput input, LeadPhone leadPhone) {
        Set<CheckNumber> numbers = input.numbersUsedOrNull();
        if (input.methodOrNull() == CheckMethod.IN_PERSON) {
            return numbers == null;
        }
        if (numbers == null || numbers.isEmpty()) {
            return false;
        }
        return input.answer() != OldConfirmationReply.AGREED
                || PaperCheckPolicy.independentNumber(numbers, sentByLandlord(input), leadPhone);
    }

    private static boolean sentByLandlord(AnswerInput input) {
        return LeadSender.LANDLORD.name().equals(input.leadSentBy());
    }
}
