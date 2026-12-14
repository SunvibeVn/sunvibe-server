package vn.sunvibe.listing.core.application.query;

/**
 * What every accepted report request gets back (listing-detail E07-S2 spec E07S2-D1, D2): the company's contact channel,
 * or null when none is set. It is the same whether the report was stored, absorbed, dropped or switched off, so the
 * answer tells nothing about the code or the listing.
 *
 * @param companyChannelOrNull the configured channel, trimmed, or null
 */
public record ListingReportResult(String companyChannelOrNull) {
}
