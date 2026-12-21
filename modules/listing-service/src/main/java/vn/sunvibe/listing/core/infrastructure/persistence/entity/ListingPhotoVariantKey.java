package vn.sunvibe.listing.core.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import vn.sunvibe.media.common.VariantKind;

import java.io.Serializable;
import java.util.Objects;

/** JPA Key - one of the three processed copies of a photo (listing-publish E06-S12 spec 5.4). */
@Embeddable
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class ListingPhotoVariantKey implements Serializable {

    @Column(name = "photo_id", length = 26)
    private String photoId;

    @Enumerated(EnumType.STRING)
    @Column(name = "variant", length = 10)
    private VariantKind kind;

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof ListingPhotoVariantKey key)) {
            return false;
        }
        return Objects.equals(photoId, key.photoId) && kind == key.kind;
    }

    @Override
    public int hashCode() {
        return Objects.hash(photoId, kind);
    }

    @Override
    public String toString() {
        return "ListingPhotoVariantKey[" + photoId + "/" + kind + "]";
    }
}
