package vn.sunvibe.brokerage.core.application.command;

import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawalType;
import vn.sunvibe.brokerage.core.domain.model.agreement.WithdrawalChannel;

import java.time.LocalDate;

/**
 * Staff record that the owner withdrew or narrowed the photo permission outside the site (brokerage-agreement US-7 AC-1,
 * BR-9, BR-16; E05-S9b spec 3.1, S9b-D6). No data version: the owner's word is recorded on the state read under the
 * locks, whatever the caller's page showed (S9b-D6's named narrowing).
 *
 * @param source who said it and how, as sent; trimmed and checked by the domain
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
