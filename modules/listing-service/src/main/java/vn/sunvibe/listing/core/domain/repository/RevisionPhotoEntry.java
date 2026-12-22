package vn.sunvibe.listing.core.domain.repository;

import java.time.Instant;

/**
 * A photo's membership of one revision of its listing (listing-publish E06-S11 spec 5.4, E06-S13 spec 5.4): when it was
 * added, its place in the Sale's order when it has one, whether it is the cover and, once taken out of the Draft, when
 * and by whom. A removed membership stays stored with the place and the cover it had (listing-publish BR-5).
 */
public record RevisionPhotoEntry(String listingId, int revisionNo, String photoId, Instant addedAt,
                                 Instant removedAtOrNull, String removedByOrNull, Integer positionOrNull,
                                 boolean cover) {

    public RevisionPhotoEntry {
        if (listingId == null || photoId == null || addedAt == null || revisionNo < 1) {
            throw new IllegalArgumentException("a revision's photo needs its listing, revision, photo and time");
        }
        if ((removedAtOrNull == null) != (removedByOrNull == null)) {
            throw new IllegalArgumentException("a removal has its time and its remover");
        }
        if (positionOrNull != null && positionOrNull < 1) {
            throw new IllegalArgumentException("a place starts at 1");
        }
    }

    /** A membership without a place that is not the cover. */
    public RevisionPhotoEntry(String listingId, int revisionNo, String photoId, Instant addedAt,
                              Instant removedAtOrNull, String removedByOrNull) {
        this(listingId, revisionNo, photoId, addedAt, removedAtOrNull, removedByOrNull, null, false);
    }

    /** A photo added to the revision and not taken out: last, and not the cover. */
    public static RevisionPhotoEntry added(String listingId, int revisionNo, String photoId, Instant addedAt) {
        return new RevisionPhotoEntry(listingId, revisionNo, photoId, addedAt, null, null);
    }

    public boolean removed() {
        return removedAtOrNull != null;
    }
}
