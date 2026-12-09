package vn.sunvibe.listing.core.domain.model.report;

/**
 * Why a visitor reports a listing (listing-detail BR-11; E07-S2 spec E07S2-D18): the six reasons of the brief, stored
 * by name in {@code listing_reports.category}.
 */
public enum ListingReportCategory {
    WRONG_INFORMATION,
    ALREADY_RENTED,
    SUSPECTED_SCAM,
    MONEY_REQUESTED,
    PRIVACY_EXPOSURE,
    OTHER
}
