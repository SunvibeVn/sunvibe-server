package vn.sunvibe.property.core.domain.model.party;

import java.time.LocalDate;

/**
 * A landlord's withdrawal or stop as staff heard it (property-create paper-owner spec 4.7).
 *
 * @param toldOn the day the landlord said it
 */
public record WithdrawalReport(LocalDate toldOn, WithdrawalChannel channel, WithdrawalInformant informant) {

    public WithdrawalReport {
        if (toldOn == null) {
            throw new IllegalArgumentException("Told on is required.");
        }
        if (channel == null) {
            throw new IllegalArgumentException("Channel is required.");
        }
        if (informant == null) {
            throw new IllegalArgumentException("Informant is required.");
        }
    }
}
