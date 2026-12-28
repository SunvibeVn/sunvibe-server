package vn.sunvibe.property.core.presentation.dto.request.landlord;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.ContactCheckOutcome;
import vn.sunvibe.property.core.domain.model.party.LeadSender;

import java.time.Instant;
import java.util.List;

/**
 * What a checker heard from a landlord whose contact waits for a check (property-create paper-owner spec 7.1). Read strictly: a
 * field it does not declare is a 400. Which fields an outcome needs, and which it refuses, is the use case's question.
 */
public record LandlordContactCheckRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Accepted evidence of this lead that names the landlord")
        @NotNull @Pattern(regexp = PaperCheckRequest.ID_ALPHABET) @Size(min = 1, max = PaperCheckRequest.ID_LENGTH) String proofId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The version of the landlord's record as the caller read"
                + " it")
        @NotNull Long landlordVersion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "NEW_CONTACT: what waits is right and is used from now"
                + " on. CHECKED_CONTACT: the contact in use is right and what waits is dropped. STAFF_SENT_LEAD: no check, only that"
                + " staff sent this lead; of the other fields it takes proofId, landlordVersion and basis alone")
        @NotNull ContactCheckOutcome outcome,
        @Schema(nullable = true, description = "Needed, but for STAFF_SENT_LEAD") CheckMethod method,
        @Schema(nullable = true, description = "When they spoke: after the last change of the contact, now at the latest. Needed, but"
                + " for STAFF_SENT_LEAD")
        Instant contactedAt,
        @Schema(nullable = true, description = "The numbers called; absent for a check in person. LANDLORD_PHONE is the phone that is"
                + " in use after this check")
        @Size(max = PaperCheckRequest.MAX_NUMBERS) List<@NotNull CheckNumber> numbersUsed,
        @Schema(nullable = true, description = "Who sent the lead, as the landlord said. Needed, but for STAFF_SENT_LEAD")
        LeadSender leadSentBy,
        @Schema(nullable = true, description = "The name that is in use after this check is the one on the paper of every home; must be"
                + " true. Needed, but for STAFF_SENT_LEAD")
        Boolean nameMatchesPaper,
        @Schema(nullable = true, example = "landlord-check-2027-01", description = "The version of the questions that were asked."
                + " Needed, but for STAFF_SENT_LEAD")
        @Size(max = PaperCheckRequest.MAX_VERSION) String questionVersion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "What was heard, at most 2000 characters and without an"
                + " identity number")
        @NotNull @Size(max = PaperCheckRequest.MAX_TEXT_READ) String basis) {

    /** The evidence and the version only: the rest is about the landlord. */
    @Override
    public String toString() {
        return "LandlordContactCheckRequest[" + proofId + ", " + landlordVersion + "]";
    }
}
