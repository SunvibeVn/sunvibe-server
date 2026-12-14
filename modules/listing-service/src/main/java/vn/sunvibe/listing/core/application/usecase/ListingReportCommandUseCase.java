package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.application.command.ListingReportCommand;
import vn.sunvibe.listing.core.application.query.ListingReportResult;

/**
 * Use Case - an anonymous visitor reports a listing (listing-detail US-8, BR-11; E07-S2 spec 3.4, E07S2-D1; E07-S3 spec
 * E07S3-D1). Anyone may call it; it never says whether the code names a listing or whether anything was stored. The
 * report route answers through {@link #switchedOffAnswer()} in every environment; {@link #submit} is kept with no entry
 * point (owner 2026-12-10).
 */
public interface ListingReportCommandUseCase {

    /**
     * Checks the content, then, with the slice switched on and a known listing, stores the report unless the same caller
     * reported the same listing for the same reason in the last 24 hours. A value that breaks its rule throws
     * {@link vn.sunvibe.listing.core.domain.exception.ListingReportValueException}; every other case returns the same
     * result.
     */
    ListingReportResult submit(ListingReportCommand command);

    /**
     * The answer of the switched-off report route, the same for every request: the company channel, with nothing read,
     * stored, hashed or logged (listing-detail E07-S3 spec E07S3-D1).
     */
    ListingReportResult switchedOffAnswer();
}
