package vn.sunvibe.listing.core.domain.repository;

import vn.sunvibe.listing.core.domain.model.report.ListingReport;

import java.time.Instant;
import java.util.Optional;

/**
 * Repository Interface - the reports of listings (listing-detail E07-S2 spec E07S2-D6, D7): insert-only, never read
 * back in this slice.
 */
public interface ListingReportDomainRepository {

    /** The listing of a well-formed public code, in any state, with its live revision's number when it has one. */
    Optional<ReportedListing> findReportedListing(String code);

    /**
     * Stores the report unless one of the same listing, category and IP hash was stored after {@code repeatSince}, in the
     * caller's transaction (E07S2-D6). True when stored, false when absorbed.
     */
    boolean addUnlessRepeated(ListingReport report, Instant repeatSince);
}
