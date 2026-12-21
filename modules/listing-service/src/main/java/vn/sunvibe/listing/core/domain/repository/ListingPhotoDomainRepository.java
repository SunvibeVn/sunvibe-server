package vn.sunvibe.listing.core.domain.repository;

import vn.sunvibe.listing.core.domain.exception.PhotoUploadKeyTakenException;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Repository Interface - the photos of listings and their memberships of revisions (listing-publish E06-S11 spec 5.4).
 * A photo changes only through the guarded updates, each of which answers whether its row changed; a photo or a
 * membership is never deleted (listing-publish BR-5).
 */
public interface ListingPhotoDomainRepository {

    /** The photo this uploader created under the upload key. */
    Optional<ListingPhoto> findByUploadKey(String uploadedBy, String uploadKey);

    /** The photo when it is one of the listing's. */
    Optional<ListingPhoto> findInListing(String listingId, String photoId);

    /** The photo's membership of that revision, removed or not. */
    Optional<RevisionPhotoEntry> findMembership(String listingId, int revisionNo, String photoId);

    /**
     * The photo's membership of the revision it was created in, removed or not: the lowest numbered one, since a later
     * revision can only take over a photo that exists. Its content upload concerns that revision.
     */
    Optional<RevisionPhotoEntry> findFirstMembership(String listingId, String photoId);

    /** The revision's memberships not removed, each with its photo, in (added time, photo id) order. */
    List<Member> findMembers(String listingId, int revisionNo);

    /**
     * How many of the revision's memberships not removed hold a live photo, the rule of {@link ListingPhoto#isLive} and
     * of {@link ListingDomainRepository#findDraftPhotos}.
     */
    int countLive(String listingId, int revisionNo, Instant now);

    /** Holds the uploader's lock until the transaction ends: their creates and claims are counted one at a time. */
    void lockUploader(String uploadedBy);

    /** How many photo records the uploader created after the instant. */
    int countCreatedSince(String uploadedBy, Instant since);

    /** When the oldest of the records {@link #countCreatedSince} counts was created. */
    Optional<Instant> oldestCreatedSince(String uploadedBy, Instant since);

    /** How many content uploads of the uploader hold a photo now. */
    int countLiveClaims(String uploadedBy, Instant now);

    /** When the first of the claims {@link #countLiveClaims} counts ends. */
    Optional<Instant> earliestClaimEnd(String uploadedBy, Instant now);

    /**
     * Inserts a photo with its first membership, and flushes, so the unique keys refuse here.
     *
     * @throws PhotoUploadKeyTakenException the uploader has used this upload key
     */
    void insert(ListingPhoto photo, RevisionPhotoEntry entry);

    /** Takes the photo for one content upload unless it is received or another claim still runs at {@code now}. */
    boolean claim(String photoId, String token, Instant now, Instant until);

    /** The holder of the token hands the stored bytes in: the photo is received, with the history row, once. */
    boolean markReceived(String listingId, String photoId, String token, Instant receivedAt, String quarantineKey,
                         ListingHistoryEntry entry);

    /** Ends the claim of that token; any other claim stays. */
    boolean release(String photoId, String token);

    /** Takes the photo out of the revision once, with the history row when one is given. */
    boolean markRemoved(String listingId, int revisionNo, String photoId, String removedBy, Instant removedAt,
                        ListingHistoryEntry entryOrNull);

    /** A photo of a revision with its membership. */
    record Member(RevisionPhotoEntry entry, ListingPhoto photo) {
    }
}
