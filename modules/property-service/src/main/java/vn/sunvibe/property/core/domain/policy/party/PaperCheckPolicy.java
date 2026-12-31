package vn.sunvibe.property.core.domain.policy.party;

import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperRefusalReason;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.LeadPhoneReason;
import vn.sunvibe.property.core.domain.model.party.LeadSender;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * When a call to the landlord or a meeting with them is enough to accept what a paper says (property-create paper-owner spec
 * 4.4; property-create BR-26, BR-28). It reads facts only and says nothing about who may check.
 */
public final class PaperCheckPolicy {

    /** The version of the questions a checker asks; it is stored with the check. */
    public static final String QUESTION_VERSION = "landlord-check-2027-01";

    private PaperCheckPolicy() {
    }

    /**
     * What the checker states.
     *
     * @param numbersUsed      the numbers called; null when the body names none, as a meeting has to
     * @param nameMatchesPaper the name the record will carry is the one on the paper
     */
    public record CheckInput(CheckMethod method, Instant contactedAt, Set<CheckNumber> numbersUsed, LeadSender leadSentBy,
                             boolean nameMatchesPaper) {
    }

    /**
     * What is known about the phone of the lead, without the phone.
     *
     * @param answered      false when nobody could say anything about it
     * @param staffPhone    it belongs to a staff account
     * @param staffSentLead an earlier check of the lead heard that staff sent it
     * @param dropped       it stopped counting when a landlord record gave up its phone
     * @param sameAsRecord  it equals the phone the record has now, whatever was typed; for a recheck the one it would have
     * @param spokeBefore   the lead spoke for the landlord before the contact changed; a check of new evidence never asks
     */
    public record LeadPhone(boolean answered, boolean staffPhone, boolean staffSentLead, boolean dropped, boolean sameAsRecord,
                            boolean spokeBefore) {

        public LeadPhone(boolean answered, boolean staffPhone, boolean staffSentLead, boolean dropped, boolean sameAsRecord) {
            this(answered, staffPhone, staffSentLead, dropped, sameAsRecord, true);
        }

        public LeadPhone withoutEarlierEvidence() {
            return new LeadPhone(answered, staffPhone, staffSentLead, dropped, sameAsRecord, false);
        }
    }

    /**
     * The fields that keep this check from being enough, in the order of the body; empty when it is enough.
     *
     * @param earliestAfterOrNull the last stop that the call or meeting has to come after; null when nothing ever stopped
     */
    public static List<String> violations(CheckInput input, LeadPhone leadPhone, Instant now, Instant earliestAfterOrNull) {
        List<String> fields = new ArrayList<>();
        if (input.contactedAt().isAfter(now)
                || earliestAfterOrNull != null && !input.contactedAt().isAfter(earliestAfterOrNull)) {
            fields.add("contactedAt");
        }
        if (!numbersAreEnough(input, leadPhone)) {
            fields.add("numbersUsed");
        }
        if (!input.nameMatchesPaper()) {
            fields.add("nameMatchesPaper");
        }
        return List.copyOf(fields);
    }

    /**
     * A meeting takes no list of numbers. A call needs an independent number and the record's phone, unless the lead's phone that
     * served is that phone.
     */
    private static boolean numbersAreEnough(CheckInput input, LeadPhone leadPhone) {
        Set<CheckNumber> numbers = input.numbersUsed();
        if (input.method() == CheckMethod.IN_PERSON) {
            return numbers == null;
        }
        if (numbers == null) {
            return false;
        }
        boolean sentByLandlord = input.leadSentBy() == LeadSender.LANDLORD;
        boolean recordsPhone = numbers.contains(CheckNumber.LANDLORD_PHONE)
                || leadPhoneServes(numbers, sentByLandlord, leadPhone) && leadPhone.sameAsRecord();
        return independentNumber(numbers, sentByLandlord, leadPhone) && recordsPhone;
    }

    /**
     * Whether one of these numbers does not come from whoever typed the landlord's contact: the lead's phone when the landlord sent
     * the lead, or one read on the original document.
     */
    public static boolean independentNumber(Set<CheckNumber> numbers, boolean sentByLandlord, LeadPhone leadPhone) {
        return leadPhoneServes(numbers, sentByLandlord, leadPhone) || numbers.contains(CheckNumber.ORIGINAL_DOCUMENT_PHONE);
    }

    private static boolean leadPhoneServes(Set<CheckNumber> numbers, boolean sentByLandlord, LeadPhone leadPhone) {
        return numbers.contains(CheckNumber.LEAD_PHONE) && sentByLandlord && unusable(leadPhone).isEmpty();
    }

    /** Why the lead's phone never counts as an independent number, the first reason of the enum; empty when it may. */
    public static Optional<LeadPhoneReason> unusable(LeadPhone leadPhone) {
        if (!leadPhone.answered()) {
            return Optional.of(LeadPhoneReason.NO_ANSWER);
        }
        if (leadPhone.staffPhone()) {
            return Optional.of(LeadPhoneReason.STAFF_PHONE);
        }
        if (leadPhone.staffSentLead()) {
            return Optional.of(LeadPhoneReason.STAFF_SENT_LEAD);
        }
        if (leadPhone.dropped()) {
            return Optional.of(LeadPhoneReason.DROPPED);
        }
        return leadPhone.spokeBefore() ? Optional.empty() : Optional.of(LeadPhoneReason.NO_EARLIER_EVIDENCE);
    }

    /**
     * Whether this person has used the one refusal that counts: of an account's confirmation, or of evidence on paper for a
     * reason that counts (property-create BR-28). A check that was only started is none.
     *
     * @param ofLead every proof of the lead
     */
    public static boolean countingRefusalUsed(List<OwnerProof> ofLead, String userId) {
        return ofLead.stream()
                .filter(proof -> proof.getOwnerCheck() == OwnerCheckState.REFUSED && userId.equals(proof.getOwnerCheckByUserId()))
                .anyMatch(proof -> !proof.isPaper() || counts(proof.evidenceOrNull().refusalReasonOrNull()));
    }

    /** Whether a refusal for this reason uses up the one that its checker has on a lead. */
    public static boolean counts(PaperRefusalReason reason) {
        return switch (reason) {
            case DOCUMENT_MISMATCH, LANDLORD_DENIED, OTHER_PERSON, OTHER -> true;
            case DOCUMENT_MISSING, OUT_OF_SCOPE, PHONE_OUTDATED -> false;
        };
    }
}
