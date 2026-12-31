package vn.sunvibe.listing.core.domain.repository;

import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.media.common.VariantKind;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Repository Interface - the public copies of listing photos: the record of each attempt, the photos that failed and the
 * photos of a publication (listing-publish E06-S14 spec 5.2 to 5.7; ADR-013 decision 4). Every step of a copy is one
 * update guarded on what its caller read, and answers whether it changed the row. A photo of a publication exists only for
 * a live copy, so whoever takes a copy out of that state deletes its image row in the same transaction.
 */
public interface ListingPhotoCopyDomainRepository {

    /** Whether a copy is on record that is not GONE. A database without the table has recorded none. */
    boolean anyNotGone();

    /** Whether the listing has a photo in its live revision or a copy that is not GONE; reads without a lock. */
    boolean hasPhotoWork(String listingId);

    /** The number of the live revision when its stored decision approved it: only then are its photos shown. */
    Optional<Integer> findApprovedLiveRevisionNo(String listingId);

    /** The listing's copies that are not GONE, the oldest record first. */
    List<PhotoCopy> findNotGone(String listingId);

    /** The copies that have an image row in the listing's publication. */
    Set<String> findImageIdsWithRow(String listingId);

    /** The listing's photos that could not be copied and wait for an operator. */
    Set<String> findFailedPhotoIds(String listingId);

    void deleteImageRows(Collection<String> imageIds);

    /** Records an attempt that the worker may take from {@code dueAt} on. */
    void insertAttempt(String imageId, String photoId, String listingId, int attemptNo, Instant dueAt, Instant createdAt);

    /**
     * Moves a copy to removal when its state and its token are still those the caller read. The first pass of one that
     * never went live is due at once; one that was live has none, because the consumer of the removal event takes it away.
     */
    boolean beginRemoval(PhotoCopy copy, Instant now, PhotoCopyErrorCode codeOrNull);

    /** Takes the attempt due longest that nobody claimed, once in its life; empty when none is due. */
    Optional<PhotoCopy> claimDue(String token, Instant now, Instant until);

    /** The two processed files of the photo that may become public, the larger one first. */
    List<Source> findSources(String photoId);

    /** Makes the claimed attempt live, unless it was moved to removal or its lease has ended. */
    boolean putLive(String imageId, String token, Instant now);

    /**
     * Writes the image rows of those of the copies that are live and whose photo is in the revision, READY, not removed
     * from it and not marked, with the revision's place, cover and caption.
     *
     * @return how many were written
     */
    int linkImages(String listingId, int revisionNo, Collection<String> imageIds);

    /** Records that the photo could not be copied after so many attempts. */
    void recordFailure(String photoId, String listingId, PhotoCopyErrorCode code, int attempts, Instant at);

    /** The attempts whose lease has ended, the one that ended first in front. */
    List<PhotoCopy> findLapsed(Instant now, int limit);

    /** The copies that never went live and whose next pass is due, the one due longest in front. */
    List<PhotoCopy> findDuePasses(Instant now, int limit);

    boolean recordFirstPass(String imageId, Instant at, Instant secondDueAt);

    /** Ends a copy that never went live, after its second pass. */
    boolean closeAbandoned(String imageId, Instant at);

    /** A pass that failed: it is due again then, and is counted. */
    void postponePass(String imageId, Instant dueAt, PhotoCopyErrorCode code);

    /** The listing's copies that were live and are being removed, the one removed first in front. */
    List<PhotoCopy> findLiveRemovals(String listingId, int limit);

    boolean hasLiveRemovals(String listingId);

    /**
     * Ends those of the copies that were live and are being removed.
     *
     * @return how many ended now
     */
    int markGone(Collection<String> imageIds, Instant at);

    /** A removal that failed, counted on each of its copies that is still being removed. */
    void recordRemovalFailure(Collection<String> imageIds, PhotoCopyErrorCode code);

    /** Those of the copies that are on record, whatever their state. */
    List<PhotoCopy> findByImageIds(Collection<String> imageIds);

    /** The listings with an attempt in progress or a live copy, in id order after the one given. */
    List<String> findListingsWithActiveCopies(String afterListingIdOrNull, int limit);

    /** The photos of the listing's publication in their order, each with the label its photo has now; one statement. */
    List<PublicPhotoRow> findPublicPhotos(String listingId);

    /** One of the two processed files a copy is made of, as its row describes it. */
    record Source(VariantKind kind, int attempt, long sizeBytes, String sha256) {

        /** A hash never reaches a log through this text. */
        @Override
        public String toString() {
            return "Source[" + kind + ", attempt=" + attempt + "]";
        }
    }

    /**
     * A photo of a publication (listing-publish BR-14) with the label that the permission is asked for. The label is read
     * from the photo: no public table stores it (ADR-012 decision 1).
     */
    record PublicPhotoRow(String imageId, int place, boolean cover, SpaceLabel label, String captionOrNull,
                          LocalDate capturedOn, int previewWidth, int previewHeight, int thumbnailWidth,
                          int thumbnailHeight) {

        /** Neither a caption nor the name of a public copy reaches a log through this text (SV-388 item 4). */
        @Override
        public String toString() {
            return "PublicPhotoRow[place=" + place + ", cover=" + cover + ", label=" + label + "]";
        }
    }
}
