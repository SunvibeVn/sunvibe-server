package vn.sunvibe.brokerage.core.application.command;

import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawalType;
import vn.sunvibe.brokerage.core.domain.model.agreement.WithdrawalChannel;

import java.time.LocalDate;

/**
 * Staff record that an owner withdrew their public photo permission for one item or both (brokerage-agreement US-7 AC-1,
 * BR-9, BR-16; E05-S9a spec S9a-D6). No data version: like a stop, a withdrawal is recorded on the state read under its
 * locks and is never refused because the page was stale (BR-5, E-17).
 *
 * @param source the source as sent; trimmed and checked by the domain
 */
public record AgreementRecordPhotoConsentWithdrawalCommand(String agreementId, PhotoConsentWithdrawalType type,
                                                           LocalDate reportedOn, WithdrawalChannel channel,
                                                           String source) {

    /** brokerage-agreement BR-17: the date, the channel and the source stay out of every log. */
    @Override
    public String toString() {
        return "AgreementRecordPhotoConsentWithdrawalCommand[" + agreementId + ", " + type + "]";
    }
}
