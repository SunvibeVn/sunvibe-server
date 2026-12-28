package vn.sunvibe.property.core.application.usecase.intake;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What a recorded withdrawal stopped (property-create paper-owner spec 4.7, 7.1). It names no other lead, and says no more of
 * this one than its block did before.
 */
public record LandlordWithdrawalResult(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Work on this lead ran until now, as its block showed it")
        boolean workStopped,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The result of this lead rested until now on what ended")
        boolean resultStopped,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Whether a home stopped for whatever other lead there"
                + " may be on it; it does not say that there is one")
        boolean propertyStoppedForOtherLeads,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "How many homes stopped") int properties) {
}
