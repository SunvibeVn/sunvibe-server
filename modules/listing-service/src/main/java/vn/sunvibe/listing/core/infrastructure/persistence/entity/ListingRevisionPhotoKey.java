package vn.sunvibe.listing.core.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.Objects;

/** JPA Key - one photo in one revision of its listing (listing-publish E06-S11 spec 5.4). */
@Embeddable
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class ListingRevisionPhotoKey implements Serializable {

    @Column(name = "listing_id", length = 26)
    private String listingId;

    @Column(name = "revision_no")
    private int revisionNo;

    @Column(name = "photo_id", length = 26)
    private String photoId;

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof ListingRevisionPhotoKey key)) {
            return false;
        }
        return revisionNo == key.revisionNo && Objects.equals(listingId, key.listingId)
                && Objects.equals(photoId, key.photoId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(listingId, revisionNo, photoId);
    }

    @Override
    public String toString() {
        return "ListingRevisionPhotoKey[" + listingId + "/" + revisionNo + "/" + photoId + "]";
    }
}
