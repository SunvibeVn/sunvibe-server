package vn.sunvibe.property.core.presentation.dto.request.landlord;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.LeadSender;

import java.time.Instant;
import java.util.List;

/**
 * What a checker heard when they called or met the landlord (property-create paper-owner spec 7.1). Read strictly: a field it
 * does not declare is a 400. The use case checks the text, and whether the check is enough.
 */
public record PaperCheckRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The evidence the checker read")
        @NotNull @Pattern(regexp = ID_ALPHABET) @Size(min = 1, max = ID_LENGTH) String proofId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The version of the landlord's record in that answer")
        @NotNull Long landlordVersion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull CheckMethod method,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "When they spoke, now at the latest")
        @NotNull Instant contactedAt,
        @Schema(nullable = true, description = "The numbers called; absent for a check in person")
        @Size(max = MAX_NUMBERS) List<@NotNull CheckNumber> numbersUsed,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Who sent the lead, as the landlord said")
        @NotNull LeadSender leadSentBy,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The name is the one on the paper; must be true")
        @NotNull Boolean nameMatchesPaper,
        @Schema(nullable = true, description = "Only on a lead without a result, when the paper is for one of the stopped homes that"
                + " the context lists")
        @Pattern(regexp = PROPERTY_CODE) @Size(max = MAX_PROPERTY_CODE) String stoppedPropertyCode,
        @Schema(nullable = true, description = "Whether the landlord still wants the stopped home let; exactly when such a home is"
                + " meant: the lead's own one, or the one of stoppedPropertyCode. It is not stored")
        Boolean stillWantsAdvertising,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "landlord-check-2027-01",
                description = "The version of the questions that were asked, as the context gives it")
        @NotNull @Size(max = MAX_VERSION) String questionVersion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "What was heard, at most 2000 characters and without an"
                + " identity number")
        @NotNull @Size(max = MAX_TEXT_READ) String basis,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The version of the intake in that answer")
        @NotNull Long expectedVersion) {

    static final int ID_LENGTH = 26;
    static final String ID_ALPHABET = "[0-9A-Za-z-]*";
    /** A cap on what is read: decomposed text is longer than the text that is kept. */
    static final int MAX_TEXT_READ = 4000;
    /** As many as there are kinds of number. */
    static final int MAX_NUMBERS = 3;
    private static final int MAX_VERSION = 40;
    private static final String PROPERTY_CODE = "[A-Z]{2}-[A-Z]{3}-[0-9]{3,}";
    private static final int MAX_PROPERTY_CODE = 50;

    /** The evidence and the versions only: the rest is about the landlord. */
    @Override
    public String toString() {
        return "PaperCheckRequest[" + proofId + ", " + landlordVersion + ", " + expectedVersion + "]";
    }
}
