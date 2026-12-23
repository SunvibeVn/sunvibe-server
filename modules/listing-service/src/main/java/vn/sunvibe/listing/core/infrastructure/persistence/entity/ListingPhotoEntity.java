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
import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;

import java.time.Instant;
import java.time.LocalDate;

/**
 * JPA Entity - one photo of a listing (listing-publish E06-S11 spec 5.4, E06-S12 spec 5.4). Inserted once; every later
 * change is a guarded update of {@code ListingPhotoJpaRepository}. A caption never reaches a log, so {@link #toString()}
 * shows the id only.
 */
@Entity
@Table(name = "listing_photos")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ListingPhotoEntity {

    @Id
    @Column(name = "id", length = 26)
    private String id;

    @Column(name = "listing_id", nullable = false, length = 26)
    private String listingId;

    @Column(name = "uploaded_by", nullable = false, length = 26)
    private String uploadedBy;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "upload_key", nullable = false, length = 26)
    private String uploadKey;

    @Column(name = "photographer_id", nullable = false, length = 26)
    private String photographerId;

    @Column(name = "captured_on", nullable = false)
    private LocalDate capturedOn;

    @Enumerated(EnumType.STRING)
    @Column(name = "space_label", nullable = false, length = 20)
    private SpaceLabel spaceLabel;

    @Column(name = "caption", length = 100)
    private String caption;

    @Column(name = "taken_at_unit", nullable = false)
    private boolean takenAtUnit;

    @Column(name = "unit_unoccupied", nullable = false)
    private boolean unitUnoccupied;

    @Column(name = "taken_while_permitted", nullable = false)
    private boolean takenWhilePermitted;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "content_sha256", nullable = false, length = 64)
    private String contentSha256;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private PhotoStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "upload_deadline", nullable = false)
    private Instant uploadDeadline;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "claim_token", length = 26)
    private String claimToken;

    @Column(name = "claimed_until")
    private Instant claimedUntil;

    @Column(name = "received_at")
    private Instant receivedAt;

    @Column(name = "quarantine_key", length = 80)
    private String quarantineKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "rejection_reason", length = 40)
    private PhotoRejectionReason rejectionReason;

    @Column(name = "finished_at")
    private Instant finishedAt;

    /** listing-publish BR-5: from then on the photo is not used again; null for a photo without the mark. */
    @Column(name = "barred_at")
    private Instant barredAt;

    @Column(name = "barred_by", length = 26)
    private String barredBy;

    @Override
    public String toString() {
        return "ListingPhotoEntity[" + id + "]";
    }
}
