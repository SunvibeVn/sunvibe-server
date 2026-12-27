package vn.sunvibe.brokerage.core.domain.model.agreement;

import java.time.LocalDate;

/**
 * The latest day the owner withdrew each photo item of an agreement (brokerage-agreement BR-9, BR-12; E05-S9b spec
 * S9b-D1, S9b-D3); null for an item never withdrawn. The latest day alone decides: a record dated on or after the signed
 * date exists exactly when the latest one is. Private (brokerage-agreement BR-17): no date appears in a text of this
 * record.
 */
public record PhotoConsentWithdrawals(LocalDate interiorReportedOnOrNull, LocalDate exteriorReportedOnOrNull) {

    /** No photo item was ever withdrawn. */
    public static final PhotoConsentWithdrawals NONE = new PhotoConsentWithdrawals(null, null);

    /**
     * These dates after one more record: each item the type covers keeps the later of its stored date and
     * {@code reportedOn}, so a record entered late never moves an item back.
     */
    public PhotoConsentWithdrawals with(PhotoConsentWithdrawalType type, LocalDate reportedOn) {
        return new PhotoConsentWithdrawals(
                type == PhotoConsentWithdrawalType.EXTERIOR ? interiorReportedOnOrNull
                        : later(interiorReportedOnOrNull, reportedOn),
                type == PhotoConsentWithdrawalType.INTERIOR ? exteriorReportedOnOrNull
                        : later(exteriorReportedOnOrNull, reportedOn));
    }

    /** Whether the interior and common areas are withdrawn for an agreement signed on that date; null when unknown. */
    public boolean interiorOffFor(LocalDate signedOnOrNull) {
        return offFor(interiorReportedOnOrNull, signedOnOrNull);
    }

    /** Whether the exterior is withdrawn for an agreement signed on that date; null when unknown. */
    public boolean exteriorOffFor(LocalDate signedOnOrNull) {
        return offFor(exteriorReportedOnOrNull, signedOnOrNull);
    }

    /**
     * brokerage-agreement BR-9: a withdrawal counts for every agreement signed on or before the day it was reported. An
     * unknown signed date answers off: a withdrawn photo is never shown on a doubt.
     */
    private static boolean offFor(LocalDate reportedOnOrNull, LocalDate signedOnOrNull) {
        return reportedOnOrNull != null && (signedOnOrNull == null || !reportedOnOrNull.isBefore(signedOnOrNull));
    }

    private static LocalDate later(LocalDate storedOrNull, LocalDate reportedOn) {
        return storedOrNull == null || reportedOn.isAfter(storedOrNull) ? reportedOn : storedOrNull;
    }

    /** brokerage-agreement BR-17: the reported dates stay out of every log line. */
    @Override
    public String toString() {
        return "PhotoConsentWithdrawals[hidden]";
    }
}
