package vn.sunvibe.property.core.domain.model.intake;

import vn.sunvibe.property.core.domain.model.party.WithdrawalReport;

import java.time.Instant;

/**
 * That a landlord withdrew one home, as staff recorded it on a lead; rows are only ever added (property-create paper-owner
 * spec 4.7).
 *
 * @param id         a Snowflake the caller draws, so withdrawals of one moment keep their order
 * @param intakeId   the lead's current intake then, else its latest one
 * @param recordedAt the moment a later call or meeting is compared with; the day the landlord said it is in the report
 */
public record OwnerWithdrawal(long id, String intakeId, String leadId, WithdrawalReport report, String recordedByUserId,
                              Instant recordedAt) {

    public OwnerWithdrawal {
        if (intakeId == null || leadId == null || report == null || recordedByUserId == null || recordedAt == null) {
            throw new IllegalArgumentException("A withdrawal needs its intake, its lead, its report, its author and its time.");
        }
    }

    @Override
    public String toString() {
        return "OwnerWithdrawal[" + id + " " + leadId + "]";
    }
}
