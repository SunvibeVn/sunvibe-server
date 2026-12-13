package vn.sunvibe.brokerage.core.domain.model.agreement;

import vn.sunvibe.brokerage.core.domain.exception.AgreementContentException;

import java.time.Instant;
import java.time.LocalDate;

/**
 * What staff recorded when an owner withdrew their public photo permission (brokerage-agreement US-7 AC-1, BR-9, BR-16;
 * E05-S9a spec S9a-D3): the item, the date the owner said it, how it reached Sunvibe and its source in words, who
 * recorded it and when. Private (brokerage-agreement BR-17): the date, the channel and the source reach only the staff
 * detail, never a text of this record.
 *
 * @param source trimmed, 1 to 500 UTF-16 units, no character that can hide the text
 */
public record PhotoConsentWithdrawal(PhotoConsentWithdrawalType type, LocalDate reportedOn, WithdrawalChannel channel,
                                     String source, String recordedByUserId, Instant recordedAt) {

    /** Technical bound of the source, in UTF-16 units as Bean Validation and the UI count them. */
    public static final int MAX_SOURCE_LENGTH = 500;

    /**
     * The withdrawal as staff entered it, checked in the order of E05-S9a spec S9a-D3: the type; the reported date, from
     * 2000-01-01 to {@code todayInVietnam} (brokerage-agreement BR-9: a withdrawal the owner has made); the channel; the
     * source, trimmed, 1 to 500 units and no character that can hide the text (the rule of E05-S4 spec S4-D3).
     *
     * @throws AgreementContentException on {@code type}, {@code reportedOn}, {@code channel} or {@code source}
     */
    public static PhotoConsentWithdrawal of(PhotoConsentWithdrawalType type, LocalDate reportedOn,
                                            WithdrawalChannel channel, String rawSource, LocalDate todayInVietnam,
                                            String recordedByUserId, Instant recordedAt) {
        if (type == null) {
            throw new AgreementContentException("type");
        }
        if (reportedOn == null || reportedOn.isBefore(AgreementPeriod.EARLIEST) || reportedOn.isAfter(todayInVietnam)) {
            throw new AgreementContentException("reportedOn");
        }
        if (channel == null) {
            throw new AgreementContentException("channel");
        }
        String source = rawSource == null ? "" : rawSource.strip();
        if (source.isEmpty() || source.length() > MAX_SOURCE_LENGTH || AgreementText.hidesText(source)) {
            throw new AgreementContentException("source");
        }
        return new PhotoConsentWithdrawal(type, reportedOn, channel, source, recordedByUserId, recordedAt);
    }

    /** brokerage-agreement BR-17: the type only; never the date, the channel, the source or the recorder. */
    @Override
    public String toString() {
        return "PhotoConsentWithdrawal[" + type + "]";
    }
}
