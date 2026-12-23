package vn.sunvibe.listing.core.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import vn.sunvibe.listing.core.domain.model.photo.PhotoJobErrorCode;

import java.time.Instant;

/**
 * JPA Entity - the processing job of one photo (listing-publish E06-S12 spec 5.4). Inserted once; every later change is
 * the claim of {@code ListingPhotoJobSql} or a guarded update of {@code ListingPhotoJobJpaRepository}.
 */
@Entity
@Table(name = "listing_photo_jobs")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ListingPhotoJobEntity {

    /** Work is left: claimable once {@link #dueAt} has come. Its opposite is DONE. */
    public static final String PENDING = "PENDING";

    @Id
    @Column(name = "photo_id", length = 26)
    private String photoId;

    @Column(name = "uploaded_by", nullable = false, length = 26)
    private String uploadedBy;

    @Column(name = "state", nullable = false, length = 10)
    private String state;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "limit_hits", nullable = false)
    private int limitHits;

    @Column(name = "due_at", nullable = false)
    private Instant dueAt;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "lease_token", length = 26)
    private String leaseToken;

    @Column(name = "last_run_at")
    private Instant lastRunAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "last_code", length = 40)
    private PhotoJobErrorCode lastCode;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Override
    public String toString() {
        return "ListingPhotoJobEntity[" + photoId + "]";
    }
}
