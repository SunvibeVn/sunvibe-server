package vn.sunvibe.listing.core.infrastructure.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.sunvibe.listing.core.domain.model.photo.PhotoJobErrorCode;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingPhotoJobEntity;

import java.time.Instant;

/**
 * Spring Data JPA Repository - the processing jobs of listing photos (listing-publish E06-S12 spec 5.4). Each update
 * holds its conditions itself and answers the rows written (0 or 1); the claim is in {@code ListingPhotoJobSql}.
 */
public interface ListingPhotoJobJpaRepository extends JpaRepository<ListingPhotoJobEntity, String> {

    /** On the partial index idx_listing_photo_jobs_due. */
    @Query(value = "SELECT EXISTS (SELECT 1 FROM listing_photo_jobs WHERE state = 'PENDING' AND due_at <= :now)",
            nativeQuery = true)
    boolean existsDue(@Param("now") Instant now);

    /** The due time of a claimed job is the end of its lease, so a lease that is over is not renewed. */
    @Modifying
    @Query("update ListingPhotoJobEntity j set j.dueAt = :leaseUntil"
            + " where j.photoId = :photoId and j.leaseToken = :token and j.state = 'PENDING' and j.dueAt > :now")
    int renew(@Param("photoId") String photoId, @Param("token") String token, @Param("leaseUntil") Instant leaseUntil,
              @Param("now") Instant now);

    /** The token stays: only the next claim replaces it. */
    @Modifying
    @Query("update ListingPhotoJobEntity j set j.dueAt = :dueAt, j.lastCode = :code, j.limitHits = :limitHits"
            + " where j.photoId = :photoId and j.leaseToken = :token and j.state = 'PENDING'")
    int retry(@Param("photoId") String photoId, @Param("token") String token, @Param("dueAt") Instant dueAt,
              @Param("code") PhotoJobErrorCode code, @Param("limitHits") int limitHits);

    @Modifying
    @Query("update ListingPhotoJobEntity j set j.state = 'DONE', j.leaseToken = null, j.lastCode = :code,"
            + " j.finishedAt = :now where j.photoId = :photoId and j.leaseToken = :token and j.state = 'PENDING'")
    int finish(@Param("photoId") String photoId, @Param("token") String token,
               @Param("code") PhotoJobErrorCode codeOrNull, @Param("now") Instant now);

    /** Whoever holds the job: the source is too old for any run. */
    @Modifying
    @Query("update ListingPhotoJobEntity j set j.state = 'DONE', j.leaseToken = null, j.lastCode = :code,"
            + " j.finishedAt = :now where j.photoId = :photoId and j.state = 'PENDING'")
    int close(@Param("photoId") String photoId, @Param("code") PhotoJobErrorCode code, @Param("now") Instant now);
}
