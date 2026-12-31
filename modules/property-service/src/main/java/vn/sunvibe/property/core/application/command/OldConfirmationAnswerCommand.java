package vn.sunvibe.property.core.application.command;

import vn.sunvibe.property.core.domain.model.intake.ConfirmationHolder;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationReply;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;

import java.time.Instant;
import java.util.List;

/**
 * What the landlord on paper says about the accounts that once confirmed the lead, as sent; the use case cleans the text and asks
 * which fields belong to the answer (property-create paper-owner spec 7.1, PL-49).
 *
 * @param proofId           the evidence on paper whose landlord was asked
 * @param numbersUsedOrNull the numbers called; null for a meeting and for a doubt
 * @param leadSentBy        who sent the lead: a name of {@code LeadSender}, or {@code NOT_ASKED}
 */
public record OldConfirmationAnswerCommand(String proofId, OldConfirmationReply answer, ConfirmationHolder confirmedBy,
                                           CheckMethod methodOrNull, Instant contactedAtOrNull,
                                           List<CheckNumber> numbersUsedOrNull, String leadSentBy, String questionVersion,
                                           String basis) {

    /** The evidence and the answer only: the rest is about the landlord. */
    @Override
    public String toString() {
        return "OldConfirmationAnswerCommand[" + proofId + ", " + answer + "]";
    }
}
