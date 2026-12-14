package vn.sunvibe.listing.core.infrastructure.persistence.adapter;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.sunvibe.listing.core.domain.model.report.ListingReport;
import vn.sunvibe.listing.core.domain.repository.ListingReportDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ReportedListing;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingReportEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.mapper.manual.ListingReportEntityMapper;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingReportJpaRepository;

import java.time.Instant;
import java.util.Optional;

/**
 * Repository Implementation - the reports of listings (listing-detail E07-S2 spec E07S2-D6, D7). The repeat absorber
 * takes a transaction-level advisory lock of the key (listing, category, address hash), then checks for a report of
 * that key after {@code repeatSince}, then inserts: under READ COMMITTED the EXISTS runs after the lock, so it sees the
 * row of a concurrent report that held the lock and committed. The lock is released by the caller's commit or rollback,
 * so this class has no transaction of its own and refuses to run without one: the database would release the lock at
 * once and guard nothing. The insert is a {@code persist}, so no merge SELECT precedes it, flushed in the caller's
 * transaction so a refused row fails here; the entity is detached.
 */
@Component
@RequiredArgsConstructor
public class ListingReportRepositoryAdapter implements ListingReportDomainRepository {

    private static final String LOCK_KEY_PREFIX = "listing-report:";

    private final ListingReportJpaRepository reports;
    private final ListingReportEntityMapper mapper;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public Optional<ReportedListing> findReportedListing(String code) {
        return reports.findReportedListing(code)
                .map(row -> new ReportedListing(row.getListingId(), row.getLiveRevisionNo()));
    }

    @Override
    public boolean addUnlessRepeated(ListingReport report, Instant repeatSince) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A listing report's repeat lock needs an active transaction.");
        }
        String category = report.content().category().name();
        reports.lockRepeatKey(LOCK_KEY_PREFIX + report.listingId() + ":" + category + ":" + report.ipHash());
        if (reports.existsRepeat(report.listingId(), category, report.ipHash(), repeatSince)) {
            return false;
        }
        ListingReportEntity row = mapper.toEntity(report);
        entityManager.persist(row);
        entityManager.flush();
        entityManager.detach(row);
        return true;
    }
}
