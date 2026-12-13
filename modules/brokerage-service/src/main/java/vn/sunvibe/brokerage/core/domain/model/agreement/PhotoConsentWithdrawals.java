package vn.sunvibe.brokerage.core.domain.model.agreement;

import java.time.LocalDate;

/**
 * The latest withdrawal date the owner reported for each photo item of an agreement (brokerage-agreement BR-9 "Phạm vi
 * áp"; E05-S9a spec S9a-D5). An item is off for the version that counts when its withdrawal came on or after that
 * version's signing, or when that signing date is unknown; a version signed after the withdrawal carries the owner's
 * new answer. Private (brokerage-agreement BR-17): the dates never reach a text of this value.
 *
 * @param interiorReportedOnOrNull the latest reported date of a withdrawal of the interior photos; null for none
 * @param exteriorReportedOnOrNull the latest reported date of a withdrawal of the exterior photos; null for none
 */
public record PhotoConsentWithdrawals(LocalDate interiorReportedOnOrNull, LocalDate exteriorReportedOnOrNull) {

    /** No withdrawal recorded. */
    public static final PhotoConsentWithdrawals NONE = new PhotoConsentWithdrawals(null, null);

    /** The dates with {@code reportedOn} for each item {@code type} covers, keeping the later date per item. */
    public PhotoConsentWithdrawals with(PhotoConsentWithdrawalType type, LocalDate reportedOn) {
        boolean interior = type != PhotoConsentWithdrawalType.EXTERIOR;
        boolean exterior = type != PhotoConsentWithdrawalType.INTERIOR;
        return new PhotoConsentWithdrawals(interior ? later(interiorReportedOnOrNull, reportedOn) : interiorReportedOnOrNull,
                exterior ? later(exteriorReportedOnOrNull, reportedOn) : exteriorReportedOnOrNull);
    }

    /** brokerage-agreement BR-9: the interior photos are off for a version signed on {@code signedOnOrNull}. */
    public boolean interiorOffFor(LocalDate signedOnOrNull) {
        return offFor(interiorReportedOnOrNull, signedOnOrNull);
    }

    /** brokerage-agreement BR-9: the exterior photos are off for a version signed on {@code signedOnOrNull}. */
    public boolean exteriorOffFor(LocalDate signedOnOrNull) {
        return offFor(exteriorReportedOnOrNull, signedOnOrNull);
    }

    private static boolean offFor(LocalDate withdrawnOnOrNull, LocalDate signedOnOrNull) {
        return withdrawnOnOrNull != null && (signedOnOrNull == null || !withdrawnOnOrNull.isBefore(signedOnOrNull));
    }

    private static LocalDate later(LocalDate storedOrNull, LocalDate reportedOn) {
        return storedOrNull == null || reportedOn.isAfter(storedOrNull) ? reportedOn : storedOrNull;
    }

    /** brokerage-agreement BR-17: whether each item holds a withdrawal; never its date. */
    @Override
    public String toString() {
        return "PhotoConsentWithdrawals[interior=" + (interiorReportedOnOrNull != null) + ", exterior="
                + (exteriorReportedOnOrNull != null) + "]";
    }
}
