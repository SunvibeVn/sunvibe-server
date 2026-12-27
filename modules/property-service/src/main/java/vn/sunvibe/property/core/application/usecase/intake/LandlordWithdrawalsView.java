package vn.sunvibe.property.core.application.usecase.intake;

import io.swagger.v3.oas.annotations.media.Schema;
import vn.sunvibe.property.core.domain.model.party.WithdrawalChannel;
import vn.sunvibe.property.core.domain.model.party.WithdrawalInformant;
import vn.sunvibe.property.core.domain.model.party.WithdrawalScope;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * What a withdrawal on a lead needs, and for managers what was recorded there before (property-create paper-owner spec 5.1,
 * 7.1). It holds no name and no phone of a landlord, so it is read without an access log row and while the intake is off.
 */
public record LandlordWithdrawalsView(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "What this caller may record now; LANDLORD for managers"
                + " only, and only while accepted evidence of this lead names a landlord")
        List<WithdrawalScope> scopes,
        @Schema(nullable = true, description = "The version of the lead's current intake; null without one, and a command then"
                + " sends null") Long version,
        @Schema(nullable = true, description = "What a stop of every home sends back; null without the scope LANDLORD")
        StopTarget landlord,
        @Schema(nullable = true, description = "The withdrawals that staff recorded on this lead, for managers only")
        Entries withdrawals) {

    @Schema(name = "LandlordStopTarget")
    public record StopTarget(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The accepted evidence that names the landlord")
            String proofId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long landlordVersion,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "How many homes of the landlord would stop")
            int affectedProperties) {
    }

    @Schema(name = "LandlordStopEntries")
    public record Entries(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "How many there are") long total,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The latest 50 of them, the latest first")
            List<Entry> newest) {
    }

    /** What the landlord or somebody else said, and who recorded it. */
    @Schema(name = "LandlordStopEntry")
    public record Entry(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate toldOn,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) WithdrawalChannel channel,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) WithdrawalInformant informant,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant recordedAt,
            @Schema(nullable = true, description = "The staff member; null when the account is not known any more")
            String recordedByName) {

        /** The time only: the rest is what somebody said. */
        @Override
        public String toString() {
            return "Entry[" + recordedAt + "]";
        }
    }
}
