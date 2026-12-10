package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.application.command.ListingReportCommand;
import vn.sunvibe.listing.core.application.query.ListingReportResult;

/**
 * Use Case - an anonymous visitor reports a listing (listing-detail US-8, BR-11; E07-S2 spec 3.4, E07S2-D1). Anyone may
 * call it; it never says whether the code names a listing or whether anything was stored.
 */
public interface ListingReportCommandUseCase {

    /**
     * Checks the content, then, with the slice switched on and a known listing, stores the report unless the same caller
     * reported the same listing for the same reason in the last 24 hours. A value that breaks its rule throws
     * {@link vn.sunvibe.listing.core.domain.exception.ListingReportValueException}; every other case returns the same
     * result.
     */
    ListingReportResult submit(ListingReportCommand command);
}
