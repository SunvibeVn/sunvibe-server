package vn.sunvibe.listing.core.application.shared;

/**
 * The settings of the report command (listing-detail E07-S2 spec E07S2-D2, D13), read once at start-up.
 *
 * @param reportsOn            whether {@code submit} may store a report: always off as configured (E07-S3 spec E07S3-D1,
 *                             owner 2026-12-10); when off, a valid report is answered and nothing is read or stored
 * @param companyChannelOrNull {@code app.listing.company-channel.value}, trimmed and checked, or null when blank
 */
public record ListingReportSettings(boolean reportsOn, String companyChannelOrNull) {
}
