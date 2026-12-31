package vn.sunvibe.listing.core.domain.repository;

import vn.sunvibe.listing.core.domain.exception.PhotoUploadKeyTakenException;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhotoVariant;
import vn.sunvibe.listing.core.domain.model.photo.PhotoArrangement;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.media.common.VariantKind;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Repository Interface - the photos of listings, their memberships of revisions and their processed copies
 * (listing-publish E06-S11 spec 5.4, E06-S12 spec 5.4). A photo changes only through the guarded updates, each of which
 * answers whether its row changed; a photo or a membership is never deleted (listing-publish BR-5).
 */
public interface ListingPhotoDomainRepository {

    /** The photo this uploader created under the upload key. */
    Optional<ListingPhoto> findByUploadKey(String uploadedBy, String uploadKey);

    /** The photo when it is one of the listing's. */
    Optional<ListingPhoto> findInListing(String listingId, String photoId);

    /**
     * The photo when a revision of the listing holds it now, whatever that revision's status: a membership not removed
     * (listing-publish BR-5; E06-S13 spec 4.2). A photo taken out of its only Draft is held by none.
     */
    Optional<ListingPhoto> findHeld(String listingId, String photoId);

    /** The photo's membership of that revision, removed or not. */
    Optional<RevisionPhotoEntry> findMembership(String listingId, int revisionNo, String photoId);

    /**
     * The photo's membership of the revision it was created in, removed or not: the lowest numbered one, since a later
     * revision can only take over a photo that exists. Its content upload concerns that revision.
     */
    Optional<RevisionPhotoEntry> findFirstMembership(String listingId, String photoId);

    /**
     * The revision's memberships not removed, each with its photo, in the Sale's order; those without a place come last,
     * by (added time, photo id).
     */
    List<Member> findMembers(String listingId, int revisionNo);

    /**
     * Writes the places 1 to n and the cover of the revision's photos with their history row (listing-publish US-3 AC-4;
     * E06-S13 spec 5.4). Behind the listing's row lock: the caller compared the photos with the revision's under it, so
     * a photo the revision does not hold now is a defect and throws {@link IllegalStateException}.
     */
    void arrange(String listingId, int revisionNo, PhotoArrangement arrangement, ListingHistoryEntry entry);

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

    /**
     * Marks a photo as not to be used again, once: the first mark stays (listing-publish BR-5; E06-S13 spec 3.5). From
     * then on no copy of a revision takes it over and no listing accepts its bytes; where it is shown it stays.
     *
     * @return false when its bytes have not arrived, so there is nothing to refuse, or when it was marked before
     */
    boolean bar(String photoId, String barredBy, Instant barredAt);

    /**
     * Whether a photo marked by {@link #bar}, of any listing, has this hash as the file received or as one of its
     * processed copies: an image saved from the page is no way back in.
     */
    boolean isContentBarred(String contentSha256);

    /**
     * Records the photos a return names as not accepted, on their memberships of the revision, and marks each as not to
     * be used again, as {@link #bar} does (listing-publish BR-5, BR-7; E06-S13 spec 5.4). The caller compared them with
     * the revision's photos before, so a photo the revision does not hold is a defect and throws
     * {@link IllegalStateException}.
     */
    void markNotAccepted(String listingId, int revisionNo, List<String> photoIds, String reviewerId, Instant at);

    /** The photos of the revision its return named as not accepted, in the revision's photo order. */
    List<String> findNotAccepted(String listingId, int revisionNo);

    /** The photo, whatever its listing: for its processing, which has no user (listing-publish E06-S12 spec 3.1). */
    Optional<ListingPhoto> find(String photoId);

    /**
     * Holds the lock of these bytes until the transaction ends: two uploads of one file are checked against each other
     * one at a time (listing-publish BR-5; E06-S12 spec 5.5).
     */
    void lockContent(String contentSha256);

    /**
     * The units, each once, whose listings hold a photo with this hash, as the file received or as one of its processed
     * copies, except the unit given (listing-publish BR-5; E06-S12 spec 3.5). Only a photo whose bytes arrived counts;
     * whether it was removed since, rejected or failed does not matter.
     */
    List<String> findUnitsHoldingContent(String contentSha256, String exceptUnitId);

    /** Ends a received photo with its processed copies, once. */
    boolean finishReady(String photoId, Instant finishedAt, List<ListingPhotoVariant> variants);

    /** Ends a received photo whose file is the problem, once. */
    boolean finishRejected(String photoId, PhotoRejectionReason reason, Instant finishedAt);

    /** Ends a received photo that could not be processed, once. */
    boolean finishFailed(String photoId, Instant finishedAt);

    /** The photos still waiting that were received at that time or earlier, the oldest first, at most {@code limit}. */
    List<ReceivedSource> findReceivedBefore(Instant before, int limit);

    /**
     * Which of these quarantine keys are still needed at {@code now}: the source of a photo that waits for its
     * processing, or the object of an upload that is running.
     */
    Set<String> findWaitingSourceKeys(Collection<String> keys, Instant now);

    /**
     * Those of the photos whose checking has ended and that say which copies are theirs: a READY one with recorded copies,
     * or a REJECTED or FAILED one, which has none. No photo leaves such a state again.
     */
    Set<String> findSettledPhotoIds(Collection<String> photoIds);

    /** Those of the photos that ended as REJECTED or FAILED after this time. */
    Set<String> findFailedAfter(Collection<String> photoIds, Instant after);

    /** The processed copies recorded for these photos. */
    Set<StoredVariant> findVariantKeysOf(Collection<String> photoIds);

    /**
     * The READY photos of the revision that were not removed from it, in the Sale's order, each with its place among them
     * and with whether it is marked (listing-publish E06-S14 spec 5.3). A photo whose file never came has no place.
     */
    List<ReadyPhoto> findReadyPhotos(String listingId, int revisionNo);

    /** A photo of a revision with its membership. */
    record Member(RevisionPhotoEntry entry, ListingPhoto photo) {
    }

    /** A waiting photo and where its source is. */
    record ReceivedSource(String photoId, String quarantineKey) {

        /** A key never reaches a log through this text. */
        @Override
        public String toString() {
            return "ReceivedSource[" + photoId + "]";
        }
    }

    /** One processed copy: of which photo, made by which attempt, and which of the three it is. */
    record StoredVariant(String photoId, int attempt, VariantKind kind) {
    }

    /**
     * A READY photo of a revision, not removed from it (listing-publish E06-S14 spec 5.3): its place among those photos
     * counted from 1, and whether it may not be used again ({@link #bar}).
     */
    record ReadyPhoto(String photoId, int place, boolean cover, SpaceLabel label, String captionOrNull,
                      LocalDate capturedOn, boolean marked) {

        /** A caption never reaches a log through this text (SV-388 item 4). */
        @Override
        public String toString() {
            return "ReadyPhoto[" + photoId + ", place=" + place + ", label=" + label + ", marked=" + marked + "]";
        }
    }
}
