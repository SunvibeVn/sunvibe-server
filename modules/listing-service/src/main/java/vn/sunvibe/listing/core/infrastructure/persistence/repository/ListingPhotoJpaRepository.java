package vn.sunvibe.listing.core.infrastructure.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingPhotoEntity;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Spring Data JPA Repository - the photos of listings (listing-publish E06-S11 spec 5.4). */
public interface ListingPhotoJpaRepository extends JpaRepository<ListingPhotoEntity, String> {

    /**
     * The class key of the uploader's advisory lock, "LPUP" (E06S11-P2). The two-key locks of the other modules use 2021,
     * 0x4D455553 and 0x4D455645, and PostgreSQL keeps the one-key locks apart.
     */
    int UPLOADER_LOCK_NAMESPACE = 0x4C505550;

    /**
     * The photos of a revision that count as its photos at {@code :now}: memberships not removed whose photo is received,
     * may still start its upload, or has one running. The rule of {@code ListingPhoto.isLive}.
     */
    String LIVE_OF_REVISION = " FROM listing_revision_photos m JOIN listing_photos p ON p.id = m.photo_id"
            + " WHERE m.listing_id = :listingId AND m.revision_no = :revisionNo AND m.removed_at IS NULL"
            + " AND (p.status = 'RECEIVED' OR p.upload_deadline > :now OR p.claimed_until > :now)";

    Optional<ListingPhotoEntity> findByUploadedByAndUploadKey(String uploadedBy, String uploadKey);

    Optional<ListingPhotoEntity> findByIdAndListingId(String id, String listingId);

    @Query(value = "SELECT count(*)" + LIVE_OF_REVISION, nativeQuery = true)
    int countLive(@Param("listingId") String listingId, @Param("revisionNo") int revisionNo, @Param("now") Instant now);

    /** One row per live photo of the revision, in (added time, photo id) order: at most 20, the limit of a revision. */
    @Query(value = "SELECT p.status AS \"status\", p.caption AS \"caption\"" + LIVE_OF_REVISION
            + " ORDER BY m.added_at, m.photo_id", nativeQuery = true)
    List<DraftPhotoRow> findDraftPhotos(@Param("listingId") String listingId, @Param("revisionNo") int revisionNo,
                                        @Param("now") Instant now);

    /**
     * Takes the uploader's transaction-level advisory lock: another create or claim of the same uploader waits until this
     * transaction ends. The function returns void, so the outer SELECT gives the row a type.
     */
    @Query(value = "SELECT 1 FROM (SELECT pg_advisory_xact_lock(" + UPLOADER_LOCK_NAMESPACE + ", hashtext(:uploadedBy)))"
            + " AS uploader_lock", nativeQuery = true)
    int lockUploader(@Param("uploadedBy") String uploadedBy);

    /** On idx_listing_photos_uploader. */
    @Query(value = "SELECT count(*) FROM listing_photos WHERE uploaded_by = :uploadedBy AND created_at > :since",
            nativeQuery = true)
    int countCreatedSince(@Param("uploadedBy") String uploadedBy, @Param("since") Instant since);

    /** On idx_listing_photos_uploader. */
    @Query("select min(p.createdAt) from ListingPhotoEntity p where p.uploadedBy = :uploadedBy and p.createdAt > :since")
    Optional<Instant> findOldestCreatedSince(@Param("uploadedBy") String uploadedBy, @Param("since") Instant since);

    @Query(value = "SELECT count(*) FROM listing_photos WHERE uploaded_by = :uploadedBy AND claimed_until > :now",
            nativeQuery = true)
    int countLiveClaims(@Param("uploadedBy") String uploadedBy, @Param("now") Instant now);

    @Query("select min(p.claimedUntil) from ListingPhotoEntity p where p.uploadedBy = :uploadedBy"
            + " and p.claimedUntil > :now")
    Optional<Instant> findEarliestClaimEnd(@Param("uploadedBy") String uploadedBy, @Param("now") Instant now);

    /** Takes the photo for one content upload; answers the rows written (0 or 1). */
    @Modifying
    @Query(value = "UPDATE listing_photos SET claim_token = :token, claimed_until = :until WHERE id = :id"
            + " AND status = 'AWAITING_CONTENT' AND (claimed_until IS NULL OR claimed_until <= :now)", nativeQuery = true)
    int claim(@Param("id") String id, @Param("token") String token, @Param("now") Instant now,
              @Param("until") Instant until);

    /** The holder of the token hands the bytes in; answers the rows written (0 or 1). */
    @Modifying
    @Query(value = "UPDATE listing_photos SET status = 'RECEIVED', received_at = :receivedAt, quarantine_key = :key,"
            + " claim_token = NULL, claimed_until = NULL"
            + " WHERE id = :id AND listing_id = :listingId AND claim_token = :token AND status = 'AWAITING_CONTENT'",
            nativeQuery = true)
    int markReceived(@Param("listingId") String listingId, @Param("id") String id, @Param("token") String token,
                     @Param("receivedAt") Instant receivedAt, @Param("key") String quarantineKey);

    /** Ends the claim of that token; answers the rows written (0 or 1). */
    @Modifying
    @Query(value = "UPDATE listing_photos SET claim_token = NULL, claimed_until = NULL"
            + " WHERE id = :id AND claim_token = :token", nativeQuery = true)
    int release(@Param("id") String id, @Param("token") String token);

    /** The state and caption of one live photo. */
    interface DraftPhotoRow {

        String getStatus();

        String getCaption();
    }
}
