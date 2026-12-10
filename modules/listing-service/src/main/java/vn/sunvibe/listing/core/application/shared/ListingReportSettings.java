package vn.sunvibe.listing.core.application.shared;

/**
 * The settings of the report command (listing-detail E07-S2 spec E07S2-D2, D13), read once at start-up.
 *
 * @param reportsOn            {@code app.listing.public-read.enabled}: when off, a valid report is answered and nothing is
 *                             read or stored
 * @param companyChannelOrNull {@code app.listing.company-channel.value}, trimmed and checked, or null when blank
 */
public record ListingReportSettings(boolean reportsOn, String companyChannelOrNull) {
}
