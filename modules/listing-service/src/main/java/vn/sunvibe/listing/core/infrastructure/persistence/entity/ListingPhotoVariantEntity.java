package vn.sunvibe.listing.core.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * JPA Entity - one processed copy of a photo (listing-publish E06-S12 spec 5.4). Inserted with the photo's outcome and
 * never changed. The object's key is not stored: it follows from the photo, the attempt and the kind.
 */
@Entity
@Table(name = "listing_photo_variants")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ListingPhotoVariantEntity {

    @EmbeddedId
    private ListingPhotoVariantKey id;

    @Column(name = "attempt", nullable = false)
    private int attempt;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "sha256", nullable = false, length = 64)
    private String sha256;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "width", nullable = false)
    private int width;

    @Column(name = "height", nullable = false)
    private int height;

    @Column(name = "processor_version", nullable = false, length = 100)
    private String processorVersion;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Override
    public String toString() {
        return "ListingPhotoVariantEntity[" + id + "]";
    }
}
