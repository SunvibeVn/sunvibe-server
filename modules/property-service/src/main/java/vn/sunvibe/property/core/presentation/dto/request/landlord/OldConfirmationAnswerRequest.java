package vn.sunvibe.property.core.presentation.dto.request.landlord;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import vn.sunvibe.property.core.domain.model.intake.ConfirmationHolder;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationReply;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;

import java.time.Instant;
import java.util.List;

/**
 * What the landlord on paper says about the accounts that once confirmed the lead (property-create paper-owner spec 7.1, PL-49).
 * Read strictly: a field it does not declare is a 400. Which fields an answer needs, and which it refuses, is the use case's
 * question.
 */
public record OldConfirmationAnswerRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The evidence on paper of this lead whose landlord was"
                + " asked")
        @NotNull @Pattern(regexp = PaperCheckRequest.ID_ALPHABET) @Size(min = 1, max = PaperCheckRequest.ID_LENGTH) String proofId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "AGREED: from now on only what the landlord tells staff"
                + " stops the home on this lead. NOT_AGREED: the accounts that confirmed the lead can still stop it. IN_DOUBT: something"
                + " speaks against relying on an earlier AGREED; it needs no call, and basis says what")
        @NotNull OldConfirmationReply answer,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Whose account it was, by the landlord's word")
        @NotNull ConfirmationHolder confirmedBy,
        @Schema(nullable = true, description = "Needed, but for IN_DOUBT, which has none. AGREED needs a meeting when managerChecked of"
                + " the context is true") CheckMethod method,
        @Schema(nullable = true, description = "When they spoke, now at the latest and at most 24 hours ago; for AGREED also after"
                + " callAfter of the context. Needed, but for IN_DOUBT, which has none")
        Instant contactedAt,
        @Schema(nullable = true, description = "The numbers called; absent for a meeting and for IN_DOUBT. AGREED needs LEAD_PHONE of a"
                + " lead that the landlord sent, or ORIGINAL_DOCUMENT_PHONE")
        @Size(max = PaperCheckRequest.MAX_NUMBERS) List<@NotNull CheckNumber> numbersUsed,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Who sent the lead, as the landlord said. NOT_ASKED not with"
                + " AGREED; with IN_DOUBT only STAFF or NOT_ASKED")
        @NotNull PaperCheckRefusalRequest.Sender leadSentBy,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "old-confirmations-2027-01",
                description = "The version of the questions that were asked, as accountConfirmations of the context gives it")
        @NotNull @Size(max = PaperCheckRequest.MAX_VERSION) String questionVersion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "What was heard, at most 2000 characters and without an"
                + " identity number")
        @NotNull @Size(max = PaperCheckRequest.MAX_TEXT_READ) String basis) {

    /** The evidence and the answer only: the rest is about the landlord. */
    @Override
    public String toString() {
        return "OldConfirmationAnswerRequest[" + proofId + ", " + answer + "]";
    }
}
