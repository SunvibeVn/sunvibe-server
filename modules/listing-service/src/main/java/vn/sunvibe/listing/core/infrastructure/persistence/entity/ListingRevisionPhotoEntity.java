package vn.sunvibe.listing.core.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * JPA Entity - a photo's membership of a revision (listing-publish E06-S11 spec 5.4). No JPA association: the adapter
 * reads it with its photo by the key. A removal marks the row and never deletes it.
 */
@Entity
@Table(name = "listing_revision_photos")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ListingRevisionPhotoEntity {

    @EmbeddedId
    private ListingRevisionPhotoKey id;

    @Column(name = "added_at", nullable = false)
    private Instant addedAt;

    @Column(name = "removed_at")
    private Instant removedAt;

    @Column(name = "removed_by", length = 26)
    private String removedBy;

    @Override
    public String toString() {
        return "ListingRevisionPhotoEntity[" + id + "]";
    }
}
