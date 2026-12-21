package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.domain.exception.PhotoUploadKeyTakenException;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * In-memory photos for the service tests: the live rule, the guarded updates' answers and the upload key's conflict of
 * the adapter, each call recorded in order. A photo handed out is a copy, so only the repository's methods change what is
 * stored.
 */
public class InMemoryListingPhotoRepository implements ListingPhotoDomainRepository {

    private final Map<String, ListingPhoto> photos = new LinkedHashMap<>();
    private final List<RevisionPhotoEntry> entries = new ArrayList<>();
    private final List<ListingHistoryEntry> writtenHistory = new ArrayList<>();
    private final List<String> calls;

    public InMemoryListingPhotoRepository() {
        this(new ArrayList<>());
    }

    /** Records its calls in the list given, so a test sees them in order among those of other fakes. */
    public InMemoryListingPhotoRepository(List<String> calls) {
        this.calls = calls;
    }

    /** Stores a photo and its membership as if an earlier command had, without recording a call. */
    public void put(ListingPhoto photo, RevisionPhotoEntry entry) {
        photos.put(photo.id(), copy(photo));
        entries.add(entry);
    }

    public Optional<ListingPhoto> stored(String photoId) {
        return Optional.ofNullable(photos.get(photoId)).map(InMemoryListingPhotoRepository::copy);
    }

    public List<ListingPhoto> stored() {
        return photos.values().stream().map(InMemoryListingPhotoRepository::copy).toList();
    }

    public List<RevisionPhotoEntry> entries() {
        return List.copyOf(entries);
    }

    /** The history rows written with a receipt or a removal, in order. */
    public List<ListingHistoryEntry> writtenHistory() {
        return List.copyOf(writtenHistory);
    }

    public List<String> calls() {
        return List.copyOf(calls);
    }

    @Override
    public Optional<ListingPhoto> findByUploadKey(String uploadedBy, String uploadKey) {
        calls.add("findByUploadKey");
        return photos.values().stream()
                .filter(photo -> photo.uploadedBy().equals(uploadedBy) && photo.uploadKey().equals(uploadKey))
                .findFirst().map(InMemoryListingPhotoRepository::copy);
    }

    @Override
    public Optional<ListingPhoto> findInListing(String listingId, String photoId) {
        calls.add("findInListing");
        return stored(photoId).filter(photo -> photo.listingId().equals(listingId));
    }

    @Override
    public Optional<RevisionPhotoEntry> findMembership(String listingId, int revisionNo, String photoId) {
        calls.add("findMembership");
        return entries.stream().filter(entry -> isOf(entry, listingId, revisionNo) && entry.photoId().equals(photoId))
                .findFirst();
    }

    @Override
    public Optional<RevisionPhotoEntry> findFirstMembership(String listingId, String photoId) {
        calls.add("findFirstMembership");
        return entries.stream().filter(entry -> entry.listingId().equals(listingId) && entry.photoId().equals(photoId))
                .min(Comparator.comparingInt(RevisionPhotoEntry::revisionNo));
    }

    @Override
    public List<Member> findMembers(String listingId, int revisionNo) {
        calls.add("findMembers");
        return entries.stream().filter(entry -> isOf(entry, listingId, revisionNo) && !entry.removed())
                .sorted(Comparator.comparing(RevisionPhotoEntry::addedAt).thenComparing(RevisionPhotoEntry::photoId))
                .map(entry -> new Member(entry, copy(photos.get(entry.photoId()))))
                .toList();
    }

    @Override
    public int countLive(String listingId, int revisionNo, Instant now) {
        calls.add("countLive");
        return (int) entries.stream().filter(entry -> isOf(entry, listingId, revisionNo) && !entry.removed())
                .filter(entry -> photos.get(entry.photoId()).isLive(now)).count();
    }

    @Override
    public void lockUploader(String uploadedBy) {
        calls.add("lockUploader " + uploadedBy);
    }

    @Override
    public int countCreatedSince(String uploadedBy, Instant since) {
        calls.add("countCreatedSince");
        return (int) createdSince(uploadedBy, since).count();
    }

    @Override
    public Optional<Instant> oldestCreatedSince(String uploadedBy, Instant since) {
        calls.add("oldestCreatedSince");
        return createdSince(uploadedBy, since).map(ListingPhoto::createdAt).min(Comparator.naturalOrder());
    }

    @Override
    public int countLiveClaims(String uploadedBy, Instant now) {
        calls.add("countLiveClaims");
        return (int) liveClaims(uploadedBy, now).count();
    }

    @Override
    public Optional<Instant> earliestClaimEnd(String uploadedBy, Instant now) {
        calls.add("earliestClaimEnd");
        return liveClaims(uploadedBy, now).map(ListingPhoto::claimedUntilOrNull).min(Comparator.naturalOrder());
    }

    @Override
    public void insert(ListingPhoto photo, RevisionPhotoEntry entry) {
        calls.add("insert");
        if (photos.values().stream().anyMatch(stored -> stored.uploadedBy().equals(photo.uploadedBy())
                && stored.uploadKey().equals(photo.uploadKey()))) {
            throw new PhotoUploadKeyTakenException(null);
        }
        put(photo, entry);
    }

    @Override
    public boolean claim(String photoId, String token, Instant now, Instant until) {
        calls.add("claim");
        ListingPhoto photo = photos.get(photoId);
        if (photo == null || photo.status() != PhotoStatus.AWAITING_CONTENT || photo.hasLiveClaim(now)) {
            return false;
        }
        photos.put(photoId, loaded(photo, photo.status(), token, until, null, null));
        return true;
    }

    @Override
    public boolean markReceived(String listingId, String photoId, String token, Instant receivedAt,
                                String quarantineKey, ListingHistoryEntry entry) {
        calls.add("markReceived");
        ListingPhoto photo = photos.get(photoId);
        if (photo == null || !photo.listingId().equals(listingId) || !photo.holdsClaim(token)
                || photo.status() != PhotoStatus.AWAITING_CONTENT) {
            return false;
        }
        photos.put(photoId, loaded(photo, PhotoStatus.RECEIVED, null, null, receivedAt, quarantineKey));
        writtenHistory.add(entry);
        return true;
    }

    @Override
    public boolean release(String photoId, String token) {
        calls.add("release");
        ListingPhoto photo = photos.get(photoId);
        if (photo == null || !photo.holdsClaim(token)) {
            return false;
        }
        photos.put(photoId, loaded(photo, photo.status(), null, null, null, null));
        return true;
    }

    @Override
    public boolean markRemoved(String listingId, int revisionNo, String photoId, String removedBy, Instant removedAt,
                               ListingHistoryEntry entryOrNull) {
        calls.add("markRemoved");
        for (int index = 0; index < entries.size(); index++) {
            RevisionPhotoEntry entry = entries.get(index);
            if (isOf(entry, listingId, revisionNo) && entry.photoId().equals(photoId) && !entry.removed()) {
                entries.set(index, new RevisionPhotoEntry(listingId, revisionNo, photoId, entry.addedAt(), removedAt,
                        removedBy));
                if (entryOrNull != null) {
                    writtenHistory.add(entryOrNull);
                }
                return true;
            }
        }
        return false;
    }

    private Stream<ListingPhoto> createdSince(String uploadedBy, Instant since) {
        return photos.values().stream()
                .filter(photo -> photo.uploadedBy().equals(uploadedBy) && photo.createdAt().isAfter(since));
    }

    private Stream<ListingPhoto> liveClaims(String uploadedBy, Instant now) {
        return photos.values().stream()
                .filter(photo -> photo.uploadedBy().equals(uploadedBy) && photo.hasLiveClaim(now));
    }

    private static boolean isOf(RevisionPhotoEntry entry, String listingId, int revisionNo) {
        return entry.listingId().equals(listingId) && entry.revisionNo() == revisionNo;
    }

    private static ListingPhoto copy(ListingPhoto photo) {
        return loaded(photo, photo.status(), photo.claimTokenOrNull(), photo.claimedUntilOrNull(),
                photo.receivedAtOrNull(), photo.quarantineKeyOrNull(), photo.rejectionReasonOrNull(),
                photo.finishedAtOrNull());
    }

    /** The photo before its processing ended: with this claim, or received. */
    private static ListingPhoto loaded(ListingPhoto photo, PhotoStatus status, String claimToken, Instant claimedUntil,
                                       Instant receivedAt, String quarantineKey) {
        return loaded(photo, status, claimToken, claimedUntil, receivedAt, quarantineKey, null, null);
    }

    private static ListingPhoto loaded(ListingPhoto photo, PhotoStatus status, String claimToken, Instant claimedUntil,
                                       Instant receivedAt, String quarantineKey, PhotoRejectionReason rejectionReason,
                                       Instant finishedAt) {
        return ListingPhoto.load(photo.id(), photo.listingId(), photo.uploadedBy(), photo.uploadKey(),
                photo.photographerId(), photo.capturedOn(), photo.spaceLabel(), photo.captionOrNull(),
                photo.takenAtUnit(), photo.unitUnoccupied(), photo.takenWhilePermitted(), photo.sizeBytes(),
                photo.contentSha256(), status, photo.createdAt(), photo.uploadDeadline(), claimToken, claimedUntil,
                receivedAt, quarantineKey, rejectionReason, finishedAt);
    }
}
