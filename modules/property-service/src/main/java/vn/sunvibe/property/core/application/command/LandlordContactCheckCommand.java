package vn.sunvibe.property.core.application.command;

import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.ContactCheckOutcome;
import vn.sunvibe.property.core.domain.model.party.LeadSender;

import java.time.Instant;
import java.util.List;

/**
 * What a checker heard from a landlord whose contact waits for a check, as sent; the use case cleans the text and asks which
 * fields belong to the outcome (property-create paper-owner spec 7.1). With STAFF_SENT_LEAD everything that may be null is.
 *
 * @param proofId           accepted evidence of the lead that names the landlord
 * @param landlordVersion   the version of the landlord record the checker read
 * @param numbersUsedOrNull the numbers called; null for a meeting too
 */
public record LandlordContactCheckCommand(String proofId, long landlordVersion, ContactCheckOutcome outcome,
                                          CheckMethod methodOrNull, Instant contactedAtOrNull,
                                          List<CheckNumber> numbersUsedOrNull, LeadSender leadSentByOrNull,
                                          Boolean nameMatchesPaperOrNull, String questionVersionOrNull, String basis) {

    /** The evidence and the version only: the rest is about the landlord. */
    @Override
    public String toString() {
        return "LandlordContactCheckCommand[" + proofId + ", " + landlordVersion + "]";
    }
}
