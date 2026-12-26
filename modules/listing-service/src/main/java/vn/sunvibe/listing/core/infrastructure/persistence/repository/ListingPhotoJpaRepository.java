package vn.sunvibe.listing.core.infrastructure.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingPhotoEntity;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Spring Data JPA Repository - the photos of listings (listing-publish E06-S11 spec 5.4, E06-S12 spec 5.4, E06-S13 spec
 * 5.4).
 */
public interface ListingPhotoJpaRepository extends JpaRepository<ListingPhotoEntity, String> {

    /**
     * The class key of the uploader's advisory lock, "LPUP" (E06S11-P2). The two-key locks of the other modules use 2021,
     * 0x4D455553 and 0x4D455645, and PostgreSQL keeps the one-key locks apart.
     */
    int UPLOADER_LOCK_NAMESPACE = 0x4C505550;

    /**
     * The class key of a content's advisory lock, "LPCT" (E06S12-P3), apart from {@link #UPLOADER_LOCK_NAMESPACE} and the
     * other modules' keys named there.
     */
    int CONTENT_LOCK_NAMESPACE = 0x4C504354;

    /**
     * The photos of a revision that count as its photos at {@code :now}: memberships not removed whose photo has its
     * bytes, whatever its processing made of them, may still start its upload, or has one running. The rule of
     * {@code ListingPhoto.isLive}.
     */
    String LIVE_OF_REVISION = " FROM listing_revision_photos m JOIN listing_photos p ON p.id = m.photo_id"
            + " WHERE m.listing_id = :listingId AND m.revision_no = :revisionNo AND m.removed_at IS NULL"
            + " AND (p.status <> 'AWAITING_CONTENT' OR p.upload_deadline > :now OR p.claimed_until > :now)";

    /**
     * The units, but the one given, of the listings with a photo whose received file or processed copy has the hash
     * (listing-publish BR-5). Two reads, so each uses its own index: idx_listing_photos_content_sha256 and
     * idx_listing_photo_variants_sha256.
     */
    String FIND_UNITS_HOLDING_CONTENT = "SELECT l.unit_id FROM listing_photos p JOIN listings l ON l.id = p.listing_id"
            + " WHERE p.content_sha256 = :sha256 AND p.received_at IS NOT NULL AND l.unit_id <> :exceptUnitId"
            + " UNION"
            + " SELECT l.unit_id FROM listing_photo_variants v JOIN listing_photos p ON p.id = v.photo_id"
            + " JOIN listings l ON l.id = p.listing_id"
            + " WHERE v.sha256 = :sha256 AND p.received_at IS NOT NULL AND l.unit_id <> :exceptUnitId";

    /**
     * Whether a marked photo of any listing has the hash as its received file or as a processed copy (listing-publish
     * BR-5); two reads on the two indexes of {@link #FIND_UNITS_HOLDING_CONTENT}. Only a photo with its bytes is marked.
     */
    String IS_CONTENT_BARRED = "SELECT EXISTS (SELECT 1 FROM listing_photos p"
            + " WHERE p.content_sha256 = :sha256 AND p.barred_at IS NOT NULL)"
            + " OR EXISTS (SELECT 1 FROM listing_photo_variants v JOIN listing_photos p ON p.id = v.photo_id"
            + " WHERE v.sha256 = :sha256 AND p.barred_at IS NOT NULL)";

    /**
     * The waiting photos received at {@code :before} or earlier, the oldest first. The status is a literal, so the
     * partial index idx_listing_photos_received_waiting serves it: finished photos stay in the table for good.
     */
    String FIND_RECEIVED_BEFORE = "SELECT p.id AS \"photoId\", p.quarantine_key AS \"quarantineKey\""
            + " FROM listing_photos p WHERE p.status = 'RECEIVED' AND p.received_at <= :before"
            + " ORDER BY p.received_at, p.id LIMIT :limit";

    Optional<ListingPhotoEntity> findByUploadedByAndUploadKey(String uploadedBy, String uploadKey);

    Optional<ListingPhotoEntity> findByIdAndListingId(String id, String listingId);

    /** The listing's photo when one of its revisions holds it; the memberships on idx_listing_revision_photos_photo. */
    @Query("select p from ListingPhotoEntity p where p.id = :photoId and p.listingId = :listingId"
            + " and exists (select 1 from ListingRevisionPhotoEntity m"
            + " where m.id.photoId = :photoId and m.id.listingId = :listingId and m.removedAt is null)")
    Optional<ListingPhotoEntity> findHeld(@Param("listingId") String listingId, @Param("photoId") String photoId);

    @Query(value = "SELECT count(*)" + LIVE_OF_REVISION, nativeQuery = true)
    int countLive(@Param("listingId") String listingId, @Param("revisionNo") int revisionNo, @Param("now") Instant now);

    /** One row per live photo of the revision, in (added time, photo id) order: at most 20, the limit of a revision. */
    @Query(value = "SELECT p.status AS \"status\", p.caption AS \"caption\", m.is_cover AS \"cover\"" + LIVE_OF_REVISION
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

    /**
     * Takes the transaction-level advisory lock of these bytes: another upload of the same file waits until this
     * transaction ends. The function returns void, so the outer SELECT gives the row a type.
     */
    @Query(value = "SELECT 1 FROM (SELECT pg_advisory_xact_lock(" + CONTENT_LOCK_NAMESPACE + ", hashtext(:sha256)))"
            + " AS content_lock", nativeQuery = true)
    int lockContent(@Param("sha256") String sha256);

    @Query(value = FIND_UNITS_HOLDING_CONTENT, nativeQuery = true)
    List<String> findUnitsHoldingContent(@Param("sha256") String sha256, @Param("exceptUnitId") String exceptUnitId);

    /** Marks a photo whose bytes arrived, unless it is marked already; answers the rows written (0 or 1). */
    @Modifying
    @Query(value = "UPDATE listing_photos SET barred_at = :barredAt, barred_by = :barredBy"
            + " WHERE id = :id AND barred_at IS NULL AND status <> 'AWAITING_CONTENT'", nativeQuery = true)
    int bar(@Param("id") String id, @Param("barredBy") String barredBy, @Param("barredAt") Instant barredAt);

    @Query(value = IS_CONTENT_BARRED, nativeQuery = true)
    boolean isContentBarred(@Param("sha256") String sha256);

    /** Ends a received photo; answers the rows written (0 or 1). */
    @Modifying
    @Query("update ListingPhotoEntity p set p.status = :status, p.rejectionReason = :reason, p.finishedAt = :finishedAt"
            + " where p.id = :id and p.status = vn.sunvibe.listing.core.domain.model.photo.PhotoStatus.RECEIVED")
    int finish(@Param("id") String id, @Param("status") PhotoStatus status,
               @Param("reason") PhotoRejectionReason reasonOrNull, @Param("finishedAt") Instant finishedAt);

    @Query(value = FIND_RECEIVED_BEFORE, nativeQuery = true)
    List<ReceivedSourceRow> findReceivedBefore(@Param("before") Instant before, @Param("limit") int limit);

    /** Of these photos, the ones that wait for their processing or whose upload runs at {@code :now}; on the primary key. */
    @Query(value = "SELECT p.id AS \"photoId\", p.quarantine_key AS \"quarantineKey\", p.claim_token AS \"claimToken\""
            + " FROM listing_photos p WHERE p.id IN (:photoIds) AND (p.status = 'RECEIVED' OR p.claimed_until > :now)",
            nativeQuery = true)
    List<NeededSourceRow> findNeededSources(@Param("photoIds") Collection<String> photoIds, @Param("now") Instant now);

    /** The state and caption of one live photo, and whether it is the revision's cover. */
    interface DraftPhotoRow {

        String getStatus();

        String getCaption();

        boolean getCover();
    }

    /** A waiting photo and where its source is. */
    interface ReceivedSourceRow {

        String getPhotoId();

        String getQuarantineKey();
    }

    /** A photo whose object is needed: the key of a received one, the token of a running upload. */
    interface NeededSourceRow {

        String getPhotoId();

        String getQuarantineKey();

        String getClaimToken();
    }

    /** On the primary keys of the photos and of their copies. */
    @Query(value = "SELECT p.id FROM listing_photos p WHERE p.id IN (:photoIds) AND (p.status IN ('REJECTED', 'FAILED')"
            + " OR p.status = 'READY' AND EXISTS (SELECT 1 FROM listing_photo_variants v WHERE v.photo_id = p.id))",
            nativeQuery = true)
    List<String> findSettledIds(@Param("photoIds") Collection<String> photoIds);

    /** On the primary key of the photos. */
    @Query(value = "SELECT p.id FROM listing_photos p WHERE p.id IN (:photoIds) AND p.status IN ('REJECTED', 'FAILED')"
            + " AND p.finished_at > :after", nativeQuery = true)
    List<String> findFailedIdsAfter(@Param("photoIds") Collection<String> photoIds, @Param("after") Instant after);
}
