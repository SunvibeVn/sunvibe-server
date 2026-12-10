package vn.sunvibe.listing.core.infrastructure.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingReportEntity;

import java.time.Instant;
import java.util.Optional;

/** Spring Data JPA Repository - the reports of listings (listing-detail E07-S2 spec E07S2-D6, D7). */
public interface ListingReportJpaRepository extends JpaRepository<ListingReportEntity, String> {

    /**
     * The listing of a public code with the number of its Live revision, or a null number when it has none
     * (E07S2-D7): one statement on the unique code and the Live revision index; the code is bound, never concatenated.
     */
    @Query(value = "SELECT l.id AS \"listingId\", r.revision_no AS \"liveRevisionNo\" FROM listings l"
            + " LEFT JOIN listing_revisions r ON r.listing_id = l.id AND r.status = 'LIVE'"
            + " WHERE l.code = :code", nativeQuery = true)
    Optional<ReportedListingRow> findReportedListing(@Param("code") String code);

    /**
     * Takes the repeat absorber's transaction-level advisory lock of one key (E07S2-D6): a concurrent report of the same
     * key waits until this transaction ends. The function returns void, so the outer SELECT gives the row a type.
     */
    @Query(value = "SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))) AS repeat_lock",
            nativeQuery = true)
    int lockRepeatKey(@Param("key") String key);

    /** Whether a report of the listing, category and address hash was stored after {@code repeatSince} (E07S2-D6). */
    @Query(value = "SELECT EXISTS (SELECT 1 FROM listing_reports WHERE listing_id = :listingId AND category = :category"
            + " AND ip_hash = :ipHash AND created_at > :repeatSince)", nativeQuery = true)
    boolean existsRepeat(@Param("listingId") String listingId, @Param("category") String category,
                         @Param("ipHash") String ipHash, @Param("repeatSince") Instant repeatSince);

    /** The reported listing's row of {@link #findReportedListing}. */
    interface ReportedListingRow {

        String getListingId();

        Integer getLiveRevisionNo();
    }
}
