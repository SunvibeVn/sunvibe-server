package vn.sunvibe.brokerage.core.domain.model.agreement;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import vn.sunvibe.brokerage.core.domain.exception.AgreementContentException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The record of a photo permission the owner withdrew or narrowed (brokerage-agreement US-7 AC-1, BR-9, BR-17; E05-S9b
 * spec S9b-D3, WD-1): what was withdrawn, the reported date from 2000-01-01 to today in Vietnam, the channel, and the
 * source trimmed under the character rule; the first bad field answers, and no private value is in a text.
 */
class PhotoConsentWithdrawalTest {

    private static final Instant NOW = Instant.parse("2027-01-20T03:00:00.123456Z");
    private static final LocalDate TODAY = LocalDate.parse("2027-01-20");
    private static final LocalDate REPORTED = LocalDate.parse("2027-01-18");
    private static final String SOURCE = "The owner called the assigned Sale.";
    private static final String EMOJI = "\uD83D\uDE00";

    @Test
    void of_validValues_sourceStripped() {
        PhotoConsentWithdrawal withdrawal = PhotoConsentWithdrawal.of(PhotoConsentWithdrawalType.INTERIOR, REPORTED,
                WithdrawalChannel.PHONE_CALL, "  " + SOURCE + "\n", TODAY, "S1", NOW);

        assertEquals(new PhotoConsentWithdrawal(PhotoConsentWithdrawalType.INTERIOR, REPORTED,
                WithdrawalChannel.PHONE_CALL, SOURCE, "S1", NOW), withdrawal);
        assertEquals(500, of(REPORTED, " " + "a".repeat(500) + " ").source().length());
    }

    @Test
    void of_todayInVietnam_acceptedTomorrowRefused() {
        assertEquals(TODAY, of(TODAY, SOURCE).reportedOn());
        assertEquals("reportedOn", refused(() -> of(TODAY.plusDays(1), SOURCE)));
    }

    @Test
    void of_earliestDate_acceptedDayBeforeRefused() {
        assertEquals(LocalDate.parse("2000-01-01"), of(LocalDate.parse("2000-01-01"), SOURCE).reportedOn());
        assertEquals("reportedOn", refused(() -> of(LocalDate.parse("1999-12-31"), SOURCE)));
    }

    @Test
    void of_eachBadValue_itsField() {
        assertEquals("type", refused(() -> PhotoConsentWithdrawal.of(null, REPORTED, WithdrawalChannel.EMAIL, SOURCE,
                TODAY, "S1", NOW)));
        assertEquals("reportedOn", refused(() -> of(null, SOURCE)));
        assertEquals("channel", refused(() -> PhotoConsentWithdrawal.of(PhotoConsentWithdrawalType.BOTH, REPORTED, null,
                SOURCE, TODAY, "S1", NOW)));
        for (String bad : new String[]{null, "", "   ", "\n\t", "a".repeat(501), "A\u0000B", "A\u202EB"}) {
            assertEquals("source", refused(() -> of(REPORTED, bad)));
        }
    }

    @Test
    void of_severalFaults_firstFieldInOrder() {
        assertEquals("type", refused(() -> PhotoConsentWithdrawal.of(null, null, null, null, TODAY, "S1", NOW)));
        assertEquals("reportedOn", refused(() -> PhotoConsentWithdrawal.of(PhotoConsentWithdrawalType.EXTERIOR,
                TODAY.plusDays(1), null, null, TODAY, "S1", NOW)));
        assertEquals("channel", refused(() -> PhotoConsentWithdrawal.of(PhotoConsentWithdrawalType.EXTERIOR, REPORTED,
                null, " ", TODAY, "S1", NOW)));
    }

    /** The page counts the same units, so what it lets through is never refused for its length. */
    @Test
    void of_sourceWithEmoji_countedInUtf16Units() {
        assertEquals(EMOJI.repeat(250), of(REPORTED, EMOJI.repeat(250)).source());
        assertEquals("source", refused(() -> of(REPORTED, EMOJI.repeat(251))));
    }

    /** A stored record outside these rules is a data fault, never a request error. */
    @Test
    void constructor_whatNoStoredRowHolds_illegalArgument() {
        List<Executable> refused = List.of(
                () -> withdrawal(null, REPORTED, WithdrawalChannel.EMAIL, SOURCE, "S1", NOW),
                () -> withdrawal(PhotoConsentWithdrawalType.BOTH, null, WithdrawalChannel.EMAIL, SOURCE, "S1", NOW),
                () -> withdrawal(PhotoConsentWithdrawalType.BOTH, LocalDate.parse("1999-12-31"),
                        WithdrawalChannel.EMAIL, SOURCE, "S1", NOW),
                () -> withdrawal(PhotoConsentWithdrawalType.BOTH, REPORTED, null, SOURCE, "S1", NOW),
                () -> withdrawal(PhotoConsentWithdrawalType.BOTH, REPORTED, WithdrawalChannel.EMAIL, null, "S1", NOW),
                () -> withdrawal(PhotoConsentWithdrawalType.BOTH, REPORTED, WithdrawalChannel.EMAIL, " ", "S1", NOW),
                () -> withdrawal(PhotoConsentWithdrawalType.BOTH, REPORTED, WithdrawalChannel.EMAIL, "a".repeat(501),
                        "S1", NOW),
                () -> withdrawal(PhotoConsentWithdrawalType.BOTH, REPORTED, WithdrawalChannel.EMAIL, SOURCE, null, NOW),
                () -> withdrawal(PhotoConsentWithdrawalType.BOTH, REPORTED, WithdrawalChannel.EMAIL, SOURCE, "S1", null));
        for (int index = 0; index < refused.size(); index++) {
            assertThrows(IllegalArgumentException.class, refused.get(index), "case " + index);
        }
    }

    /** brokerage-agreement BR-17: the date, the channel, the source and the recorder stay out of every log line. */
    @Test
    void toString_holdsTheTypeOnly() {
        assertEquals("PhotoConsentWithdrawal[INTERIOR]", of(REPORTED, SOURCE).toString());
    }

    private static PhotoConsentWithdrawal of(LocalDate reportedOn, String source) {
        return PhotoConsentWithdrawal.of(PhotoConsentWithdrawalType.INTERIOR, reportedOn, WithdrawalChannel.PHONE_CALL,
                source, TODAY, "S1", NOW);
    }

    private static PhotoConsentWithdrawal withdrawal(PhotoConsentWithdrawalType type, LocalDate reportedOn,
                                                     WithdrawalChannel channel, String source, String recordedBy,
                                                     Instant recordedAt) {
        return new PhotoConsentWithdrawal(type, reportedOn, channel, source, recordedBy, recordedAt);
    }

    private static String refused(Executable call) {
        return assertThrows(AgreementContentException.class, call).field();
    }
}
