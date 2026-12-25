package vn.sunvibe.property.core.application.command;

import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.LeadSender;

import java.time.Instant;
import java.util.List;

/**
 * What a checker states about a call to the landlord or a meeting with them, as sent; the use case cleans the text
 * (property-create paper-owner spec 7.1).
 *
 * @param landlordVersion the version of the landlord record the checker read
 * @param numbersUsed     the numbers called; null when the body names none
 * @param expectedVersion the version of the intake that holds the evidence
 */
public record PaperCheckCommand(String proofId, long landlordVersion, CheckMethod method, Instant contactedAt,
                                List<CheckNumber> numbersUsed, LeadSender leadSentBy, boolean nameMatchesPaper,
                                String questionVersion, String basis, long expectedVersion) {

    /** The evidence and the versions only: the rest is about the landlord. */
    @Override
    public String toString() {
        return "PaperCheckCommand[" + proofId + ", " + landlordVersion + ", " + expectedVersion + "]";
    }
}
