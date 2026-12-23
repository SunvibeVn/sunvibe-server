package vn.sunvibe.listing.core.infrastructure.persistence.adapter;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import vn.sunvibe.listing.core.domain.model.photo.PhotoJobErrorCode;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoJobDomainRepository;
import vn.sunvibe.listing.core.domain.repository.PhotoJobClaim;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingPhotoJobEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingPhotoJobJpaRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.support.ListingPhotoJobSql;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

/**
 * Repository Implementation - the processing jobs of listing photos (listing-publish E06-S12 spec 5.4). The claim is one
 * native statement, every later change one guarded update whose row count is the answer; no entity stays managed.
 */
@Service
@RequiredArgsConstructor
public class ListingPhotoJobRepositoryAdapter implements ListingPhotoJobDomainRepository {

    private final ListingPhotoJobJpaRepository jobs;
    private final NamedParameterJdbcTemplate jdbc;

    @PersistenceContext
    private EntityManager entityManager;

    /** Persisted, not merged: a photo that has a job already is refused, and its job stays as it is. */
    @Override
    public void enqueue(String photoId, String uploadedBy, Instant now) {
        ListingPhotoJobEntity job = ListingPhotoJobEntity.builder().photoId(photoId).uploadedBy(uploadedBy)
                .state(ListingPhotoJobEntity.PENDING).dueAt(now).createdAt(now).build();
        entityManager.persist(job);
        entityManager.flush();
        entityManager.detach(job);
    }

    @Override
    public boolean existsDue(Instant now) {
        return jobs.existsDue(now);
    }

    @Override
    public Optional<PhotoJobClaim> claimNext(Instant now, String token, Instant leaseUntil) {
        return jdbc.query(ListingPhotoJobSql.CLAIM_NEXT, new MapSqlParameterSource("token", token)
                        .addValue("now", time(now)).addValue("leaseUntil", time(leaseUntil)),
                (row, number) -> new PhotoJobClaim(row.getString("photo_id"), row.getString("uploaded_by"),
                        row.getString("lease_token"), row.getInt("attempts"), row.getInt("limit_hits")))
                .stream().findFirst();
    }

    @Override
    public boolean renew(String photoId, String token, Instant leaseUntil, Instant now) {
        return jobs.renew(photoId, token, leaseUntil, now) == 1;
    }

    @Override
    public boolean retry(String photoId, String token, Instant dueAt, PhotoJobErrorCode code, int limitHits,
                         Instant now) {
        return jobs.retry(photoId, token, dueAt, code, limitHits) == 1;
    }

    @Override
    public boolean finish(String photoId, String token, PhotoJobErrorCode codeOrNull, Instant now) {
        return jobs.finish(photoId, token, codeOrNull, now) == 1;
    }

    @Override
    public boolean close(String photoId, PhotoJobErrorCode code, Instant now) {
        return jobs.close(photoId, code, now) == 1;
    }

    private static OffsetDateTime time(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
