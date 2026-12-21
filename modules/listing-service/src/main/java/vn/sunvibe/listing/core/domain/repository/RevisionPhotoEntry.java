package vn.sunvibe.listing.core.domain.repository;

import java.time.Instant;

/**
 * A photo's membership of one revision of its listing (listing-publish E06-S11 spec 5.4): when it was added and, once
 * taken out of the Draft, when and by whom. A removed membership stays stored (listing-publish BR-5 keeps photos).
 */
public record RevisionPhotoEntry(String listingId, int revisionNo, String photoId, Instant addedAt,
                                 Instant removedAtOrNull, String removedByOrNull) {

    public RevisionPhotoEntry {
        if (listingId == null || photoId == null || addedAt == null || revisionNo < 1) {
            throw new IllegalArgumentException("a revision's photo needs its listing, revision, photo and time");
        }
        if ((removedAtOrNull == null) != (removedByOrNull == null)) {
            throw new IllegalArgumentException("a removal has its time and its remover");
        }
    }

    /** A photo added to the revision and not taken out. */
    public static RevisionPhotoEntry added(String listingId, int revisionNo, String photoId, Instant addedAt) {
        return new RevisionPhotoEntry(listingId, revisionNo, photoId, addedAt, null, null);
    }

    public boolean removed() {
        return removedAtOrNull != null;
    }
}
