package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.domain.model.report.ListingReport;
import vn.sunvibe.listing.core.domain.repository.ListingReportDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ReportedListing;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * In-memory reports for the service tests: listings known by code, each lookup and each add recorded in order, and a
 * report stored unless a stored one of the same listing, category and IP hash is newer than {@code repeatSince}.
 */
public class InMemoryListingReportRepository implements ListingReportDomainRepository {

    /** One call of {@link #addUnlessRepeated}, with its answer. */
    public record Add(ListingReport report, Instant repeatSince, boolean stored) {
    }

    private final Map<String, ReportedListing> listings = new HashMap<>();
    private final List<String> lookups = new ArrayList<>();
    private final List<Add> adds = new ArrayList<>();
    private final List<ListingReport> stored = new ArrayList<>();

    /** Makes the listing known under its public code. */
    public void knowListing(String code, ReportedListing listing) {
        listings.put(code, listing);
    }

    @Override
    public Optional<ReportedListing> findReportedListing(String code) {
        lookups.add(code);
        return Optional.ofNullable(listings.get(code));
    }

    @Override
    public boolean addUnlessRepeated(ListingReport report, Instant repeatSince) {
        boolean repeated = stored.stream().anyMatch(earlier -> earlier.listingId().equals(report.listingId())
                && earlier.content().category() == report.content().category()
                && earlier.ipHash().equals(report.ipHash())
                && earlier.createdAt().isAfter(repeatSince));
        if (!repeated) {
            stored.add(report);
        }
        adds.add(new Add(report, repeatSince, !repeated));
        return !repeated;
    }

    /** The codes looked up, in order. */
    public List<String> lookups() {
        return List.copyOf(lookups);
    }

    /** The adds asked for, in order, stored or absorbed. */
    public List<Add> adds() {
        return List.copyOf(adds);
    }

    /** The reports stored, in order. */
    public List<ListingReport> stored() {
        return List.copyOf(stored);
    }
}
