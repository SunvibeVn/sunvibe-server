package vn.sunvibe.property.core.domain.model.intake;

import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;

import java.time.Instant;
import java.util.List;

/**
 * What the landlord on paper answered about the confirmations that accounts gave on the lead before, as an independent checker
 * stored it; rows are only ever added (property-create paper-owner spec 4.7, PL-49). A component that may be missing ends in
 * {@code OrNull}.
 *
 * @param id                a Snowflake the caller draws, so answers of one moment keep their order
 * @param proofId           the evidence on paper that the answer is about
 * @param contactedAtOrNull when the landlord was asked; null for a doubt, which has no call
 * @param numbersUsed       the numbers the checker called, in the order of {@link CheckNumber}; empty without a call
 * @param leadSentBy        who sent the lead by the landlord's word: a name of {@code LeadSender}, or {@code NOT_ASKED}
 * @param questionVersion   the version of the questions that the checker read
 */
public record OldConfirmationAnswer(long id, String leadId, String proofId, OldConfirmationReply answer,
                                    ConfirmationHolder confirmedBy, Instant contactedAtOrNull, CheckMethod methodOrNull,
                                    List<CheckNumber> numbersUsed, String leadSentBy, String questionVersion, String basis,
                                    String recordedByUserId, Instant recordedAt) {

    public OldConfirmationAnswer {
        if (leadId == null || proofId == null || answer == null || confirmedBy == null || leadSentBy == null
                || questionVersion == null || basis == null || recordedByUserId == null || recordedAt == null) {
            throw new IllegalArgumentException("An answer needs its lead, its evidence, its words, its author and its time.");
        }
        numbersUsed = numbersUsed.stream().sorted().toList();
    }

    /** The basis is a note about a landlord: it stays out of every line that prints the answer. */
    @Override
    public String toString() {
        return "OldConfirmationAnswer[" + id + " " + leadId + " " + answer + " " + contactedAtOrNull + " " + recordedAt + "]";
    }
}
