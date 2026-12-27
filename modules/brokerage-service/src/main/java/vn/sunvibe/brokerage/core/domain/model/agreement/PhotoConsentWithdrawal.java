package vn.sunvibe.brokerage.core.domain.model.agreement;

import vn.sunvibe.brokerage.core.domain.exception.AgreementContentException;

import java.time.Instant;
import java.time.LocalDate;

/**
 * What staff recorded when the owner withdrew or narrowed the photo permission outside the site (brokerage-agreement US-7
 * AC-1, BR-9; E05-S9b spec S9b-D3): the items, the day the owner said it, how it came and from whom, who recorded it and
 * when. A record is never edited, deleted or undone. Private (brokerage-agreement BR-17): the date, the channel and the
 * source reach only the staff detail, never a text of this record.
 *
 * @param source trimmed, 1 to 500 UTF-16 units
 */
public record PhotoConsentWithdrawal(PhotoConsentWithdrawalType type, LocalDate reportedOn, WithdrawalChannel channel,
                                     String source, String recordedByUserId, Instant recordedAt) {

    /** Technical bound of the source, in UTF-16 units as Bean Validation and the UI count them. */
    public static final int MAX_SOURCE_LENGTH = 500;

    /**
     * Every part set, the date not before 2000-01-01, the source within its bound and without a character that can hide
     * the text (the rule of E05-S4 spec S4-D3).
     *
     * @throws IllegalArgumentException another combination: a data fault when loaded
     */
    public PhotoConsentWithdrawal {
        if (type == null || channel == null || recordedByUserId == null || recordedAt == null) {
            throw new IllegalArgumentException("A photo withdrawal needs its type, channel, recorder and moment.");
        }
        if (reportedOn == null || reportedOn.isBefore(AgreementPeriod.EARLIEST)) {
            throw new IllegalArgumentException("A photo withdrawal needs its reported date.");
        }
        if (source == null || !validText(source)) {
            throw new IllegalArgumentException("A photo withdrawal's source breaks its rule.");
        }
    }

    /**
     * The record as staff entered it, checked in the order type, reported date, channel, source; the first bad field
     * answers. The reported date is a calendar date that has come, from 2000-01-01 to {@code todayInVietnam}; the source
     * is trimmed.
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
        if (!validText(source)) {
            throw new AgreementContentException("source");
        }
        return new PhotoConsentWithdrawal(type, reportedOn, channel, source, recordedByUserId, recordedAt);
    }

    private static boolean validText(String text) {
        return !text.isBlank() && text.length() <= MAX_SOURCE_LENGTH && !AgreementText.hidesText(text);
    }

    /** brokerage-agreement BR-17: the type only; never the date, the channel, the source or the recorder. */
    @Override
    public String toString() {
        return "PhotoConsentWithdrawal[" + type + "]";
    }
}
