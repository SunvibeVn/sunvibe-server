package vn.sunvibe.property.core.presentation.dto.request.landlord;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import vn.sunvibe.property.core.domain.model.party.WithdrawalChannel;
import vn.sunvibe.property.core.domain.model.party.WithdrawalInformant;
import vn.sunvibe.property.core.domain.model.party.WithdrawalScope;

import java.time.LocalDate;

/**
 * That a landlord withdrew a home or stopped all of them, as staff heard it (property-create paper-owner spec 7.1). Read
 * strictly: a field it does not declare is a 400. The use case asks for the last three with the scope LANDLORD and refuses them
 * with the other one.
 */
public record LandlordWithdrawalRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "PROPERTY: the home of this lead; LANDLORD: every home"
                + " of the landlord, for managers only")
        @NotNull WithdrawalScope scope,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The day the landlord said it, today at the latest")
        @NotNull LocalDate toldOn,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull WithdrawalChannel channel,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull WithdrawalInformant informant,
        @Schema(nullable = true, description = "The version of the block; null while the lead has no current intake")
        Long expectedVersion,
        @Schema(nullable = true, description = "LANDLORD only: accepted evidence of this lead that names the landlord")
        @Pattern(regexp = PaperCheckRequest.ID_ALPHABET) @Size(min = 1, max = PaperCheckRequest.ID_LENGTH) String proofId,
        @Schema(nullable = true, description = "LANDLORD only: the version of the landlord's record as it was read")
        Long landlordVersion,
        @Schema(nullable = true, description = "LANDLORD only: the number of homes that stop, as it was read")
        @Min(0) Integer affectedProperties) {

    /** The scope and the versions only: the rest is what somebody said. */
    @Override
    public String toString() {
        return "LandlordWithdrawalRequest[" + scope + ", " + expectedVersion + ", " + proofId + ", " + landlordVersion + "]";
    }
}
