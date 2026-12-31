package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.domain.exception.PhotoUploadKeyTakenException;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhotoVariant;
import vn.sunvibe.listing.core.domain.model.photo.PhotoArrangement;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * In-memory photos for the service tests: the live rule, the guarded updates' answers and the upload key's conflict of
 * the adapter, each call recorded in order. A photo handed out is a copy, so only the repository's methods change what is
 * stored. What E06-S12 added records in {@link #contentCalls()}, so the older tests compare the calls they always did.
 */
public class InMemoryListingPhotoRepository implements ListingPhotoDomainRepository {

    private static final Comparator<RevisionPhotoEntry> READ_ORDER = Comparator
            .comparing(RevisionPhotoEntry::positionOrNull, Comparator.nullsLast(Comparator.<Integer>naturalOrder()))
            .thenComparing(RevisionPhotoEntry::addedAt).thenComparing(RevisionPhotoEntry::photoId);

    private final Map<String, ListingPhoto> photos = new LinkedHashMap<>();
    private final List<RevisionPhotoEntry> entries = new ArrayList<>();
    private final List<ListingHistoryEntry> writtenHistory = new ArrayList<>();
    private final Map<String, List<ListingPhotoVariant>> variants = new LinkedHashMap<>();
    private final Map<String, String> unitsOfListings = new LinkedHashMap<>();
    private final List<String> contentCalls = new ArrayList<>();
    private final List<PhotoArrangement> arrangements = new ArrayList<>();
    private final Map<String, String> marks = new LinkedHashMap<>();
    private final List<String> markCalls = new ArrayList<>();
    private final Map<String, Set<String>> notAccepted = new LinkedHashMap<>();
    private final List<String> heldReads = new ArrayList<>();
    private final List<String> readyReads = new ArrayList<>();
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

    /** The calls of the content's lock and lookups, the outcomes and the sweep's reads, in order. */
    public List<String> contentCalls() {
        return List.copyOf(contentCalls);
    }

    /** The arrangements written, in order; a list of its own, so the calls the older tests compare stay as they are. */
    public List<PhotoArrangement> arrangements() {
        return List.copyOf(arrangements);
    }

    /**
     * The marks set and asked for (listing-publish BR-5) and the photos of a return, in order; a list of its own, as
     * {@link #arrangements()}.
     */
    public List<String> markCalls() {
        return List.copyOf(markCalls);
    }

    /** The photos asked for as held by a listing, in order; a list of its own, as {@link #arrangements()}. */
    public List<String> heldReads() {
        return List.copyOf(heldReads);
    }

    /** The revisions whose READY photos were read, as "listing number"; a list of its own, as {@link #arrangements()}. */
    public List<String> readyReads() {
        return List.copyOf(readyReads);
    }

    /** The unit of a listing; one never named here is for {@link PhotoFixtures#UNIT}. */
    public void unitOf(String listingId, String unitId) {
        unitsOfListings.put(listingId, unitId);
    }

    /** The processed copies recorded for the photo. */
    public List<ListingPhotoVariant> variantsOf(String photoId) {
        return variants.getOrDefault(photoId, List.of());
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
    public Optional<ListingPhoto> findHeld(String listingId, String photoId) {
        heldReads.add(photoId);
        return stored(photoId).filter(photo -> photo.listingId().equals(listingId))
                .filter(photo -> entries.stream().anyMatch(entry -> entry.listingId().equals(listingId)
                        && entry.photoId().equals(photoId) && !entry.removed()));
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
                .sorted(READ_ORDER)
                .map(entry -> new Member(entry, copy(photos.get(entry.photoId()))))
                .toList();
    }

    @Override
    public void arrange(String listingId, int revisionNo, PhotoArrangement arrangement, ListingHistoryEntry entry) {
        arrangements.add(arrangement);
        for (String photoId : arrangement.photoIds()) {
            entries.replaceAll(member -> isOf(member, listingId, revisionNo) && member.photoId().equals(photoId)
                    && !member.removed() ? new RevisionPhotoEntry(listingId, revisionNo, photoId, member.addedAt(), null,
                    null, arrangement.photoIds().indexOf(photoId) + 1, photoId.equals(arrangement.coverPhotoIdOrNull()))
                    : member);
        }
        writtenHistory.add(entry);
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
                        removedBy, entry.positionOrNull(), entry.cover()));
                if (entryOrNull != null) {
                    writtenHistory.add(entryOrNull);
                }
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean bar(String photoId, String barredBy, Instant barredAt) {
        markCalls.add("bar " + photoId);
        ListingPhoto photo = photos.get(photoId);
        return photo != null && photo.hasContent() && marks.putIfAbsent(photoId, barredBy) == null;
    }

    @Override
    public boolean isContentBarred(String contentSha256) {
        markCalls.add("isContentBarred");
        return marks.keySet().stream().map(photos::get).anyMatch(photo -> holds(photo, contentSha256));
    }

    /** Every membership is checked before one is written, as the adapter's count rolls the whole decision back. */
    @Override
    public void markNotAccepted(String listingId, int revisionNo, List<String> photoIds, String reviewerId,
                                Instant at) {
        markCalls.add("markNotAccepted " + photoIds);
        if (!photoIds.stream().allMatch(photoId -> entries.stream().anyMatch(entry ->
                isOf(entry, listingId, revisionNo) && entry.photoId().equals(photoId) && !entry.removed()))) {
            throw new IllegalStateException("The return names a photo the revision does not hold.");
        }
        notAccepted.computeIfAbsent(listingId + " " + revisionNo, key -> new HashSet<>()).addAll(photoIds);
        photoIds.forEach(photoId -> marks.putIfAbsent(photoId, reviewerId));
    }

    @Override
    public List<String> findNotAccepted(String listingId, int revisionNo) {
        markCalls.add("findNotAccepted");
        Set<String> named = notAccepted.getOrDefault(listingId + " " + revisionNo, Set.of());
        return entries.stream().filter(entry -> isOf(entry, listingId, revisionNo) && named.contains(entry.photoId()))
                .sorted(READ_ORDER).map(RevisionPhotoEntry::photoId).toList();
    }

    @Override
    public Optional<ListingPhoto> find(String photoId) {
        contentCalls.add("find");
        return stored(photoId);
    }

    @Override
    public void lockContent(String contentSha256) {
        contentCalls.add("lockContent " + contentSha256);
    }

    @Override
    public List<String> findUnitsHoldingContent(String contentSha256, String exceptUnitId) {
        contentCalls.add("findUnitsHoldingContent");
        return photos.values().stream()
                .filter(ListingPhoto::hasContent)
                .filter(photo -> holds(photo, contentSha256))
                .map(photo -> unitsOfListings.getOrDefault(photo.listingId(), PhotoFixtures.UNIT))
                .filter(unitId -> !unitId.equals(exceptUnitId))
                .distinct()
                .toList();
    }

    @Override
    public boolean finishReady(String photoId, Instant finishedAt, List<ListingPhotoVariant> newVariants) {
        contentCalls.add("finishReady");
        if (!finish(photoId, photo -> photo.ready(finishedAt))) {
            return false;
        }
        variants.put(photoId, List.copyOf(newVariants));
        return true;
    }

    @Override
    public boolean finishRejected(String photoId, PhotoRejectionReason reason, Instant finishedAt) {
        contentCalls.add("finishRejected");
        return finish(photoId, photo -> photo.reject(reason, finishedAt));
    }

    @Override
    public boolean finishFailed(String photoId, Instant finishedAt) {
        contentCalls.add("finishFailed");
        return finish(photoId, photo -> photo.fail(finishedAt));
    }

    @Override
    public List<ReceivedSource> findReceivedBefore(Instant before, int limit) {
        contentCalls.add("findReceivedBefore");
        return photos.values().stream()
                .filter(photo -> photo.status() == PhotoStatus.RECEIVED && !photo.receivedAtOrNull().isAfter(before))
                .sorted(Comparator.comparing(ListingPhoto::receivedAtOrNull).thenComparing(ListingPhoto::id))
                .limit(limit)
                .map(photo -> new ReceivedSource(photo.id(), photo.quarantineKeyOrNull()))
                .toList();
    }

    @Override
    public Set<String> findWaitingSourceKeys(Collection<String> keys, Instant now) {
        contentCalls.add("findWaitingSourceKeys");
        return photos.values().stream()
                .filter(photo -> photo.status() == PhotoStatus.RECEIVED || photo.hasLiveClaim(now))
                .map(photo -> photo.hasContent() ? photo.quarantineKeyOrNull()
                        : PhotoObjectKeys.source(photo.id(), photo.claimTokenOrNull()))
                .filter(keys::contains)
                .collect(Collectors.toSet());
    }

    @Override
    public Set<String> findSettledPhotoIds(Collection<String> photoIds) {
        contentCalls.add("findSettledPhotoIds");
        return photoIds.stream()
                .filter(photoId -> stored(photoId).map(ListingPhoto::status)
                        .filter(status -> status == PhotoStatus.REJECTED || status == PhotoStatus.FAILED
                                || status == PhotoStatus.READY && !variantsOf(photoId).isEmpty()).isPresent())
                .collect(Collectors.toSet());
    }

    @Override
    public Set<String> findFailedAfter(Collection<String> photoIds, Instant after) {
        contentCalls.add("findFailedAfter");
        return photoIds.stream().filter(photoId -> stored(photoId)
                .filter(photo -> photo.status() == PhotoStatus.REJECTED || photo.status() == PhotoStatus.FAILED)
                .filter(photo -> photo.finishedAtOrNull().isAfter(after)).isPresent()).collect(Collectors.toSet());
    }

    @Override
    public Set<StoredVariant> findVariantKeysOf(Collection<String> photoIds) {
        contentCalls.add("findVariantKeysOf");
        return photoIds.stream()
                .flatMap(photoId -> variantsOf(photoId).stream()
                        .map(variant -> new StoredVariant(photoId, variant.attempt(), variant.kind())))
                .collect(Collectors.toSet());
    }

    /** The places are counted as the SQL counts them: among the READY photos not removed, marked ones too. */
    @Override
    public List<ReadyPhoto> findReadyPhotos(String listingId, int revisionNo) {
        readyReads.add(listingId + " " + revisionNo);
        List<RevisionPhotoEntry> ready = entries.stream()
                .filter(entry -> isOf(entry, listingId, revisionNo) && !entry.removed())
                .filter(entry -> photos.get(entry.photoId()).status() == PhotoStatus.READY)
                .sorted(READ_ORDER).toList();
        return IntStream.range(0, ready.size()).mapToObj(index -> {
            RevisionPhotoEntry entry = ready.get(index);
            ListingPhoto photo = photos.get(entry.photoId());
            return new ReadyPhoto(photo.id(), index + 1, entry.cover(), photo.spaceLabel(), photo.captionOrNull(),
                    photo.capturedOn(), marks.containsKey(photo.id()));
        }).toList();
    }

    private boolean finish(String photoId, Consumer<ListingPhoto> outcome) {
        ListingPhoto photo = photos.get(photoId);
        if (photo == null || photo.status() != PhotoStatus.RECEIVED) {
            return false;
        }
        outcome.accept(photo);
        return true;
    }

    private Stream<ListingPhoto> createdSince(String uploadedBy, Instant since) {
        return photos.values().stream()
                .filter(photo -> photo.uploadedBy().equals(uploadedBy) && photo.createdAt().isAfter(since));
    }

    private Stream<ListingPhoto> liveClaims(String uploadedBy, Instant now) {
        return photos.values().stream()
                .filter(photo -> photo.uploadedBy().equals(uploadedBy) && photo.hasLiveClaim(now));
    }

    /** The received file or one of its processed copies has the hash. */
    private boolean holds(ListingPhoto photo, String contentSha256) {
        return photo.contentSha256().equals(contentSha256)
                || variantsOf(photo.id()).stream().anyMatch(variant -> variant.sha256().equals(contentSha256));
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
