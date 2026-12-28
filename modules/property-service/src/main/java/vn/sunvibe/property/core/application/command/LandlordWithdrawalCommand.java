package vn.sunvibe.property.core.application.command;

import vn.sunvibe.property.core.domain.model.party.WithdrawalReport;
import vn.sunvibe.property.core.domain.model.party.WithdrawalScope;

/**
 * A landlord withdrew the home of a lead, or stopped everything, as staff heard it (property-create paper-owner spec 4.7,
 * 7.1). The last three belong to a stop of every home and are null otherwise.
 *
 * @param expectedVersionOrNull    the version of the intake as the caller read it; null exactly when the lead has no current one
 * @param proofIdOrNull            the accepted evidence that names the landlord
 * @param landlordVersionOrNull    the version of the landlord's record as the caller read it
 * @param affectedPropertiesOrNull the number of homes that the caller confirmed
 */
public record LandlordWithdrawalCommand(WithdrawalScope scope, WithdrawalReport report, Long expectedVersionOrNull,
                                        String proofIdOrNull, Long landlordVersionOrNull, Integer affectedPropertiesOrNull) {

    /** The scope and the versions only: the rest is what somebody said. */
    @Override
    public String toString() {
        return "LandlordWithdrawalCommand[" + scope + ", " + expectedVersionOrNull + ", " + proofIdOrNull + ", "
                + landlordVersionOrNull + "]";
    }
}
