package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhotoVariant;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository.ReadyPhoto;
import vn.sunvibe.media.common.VariantKind;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * In-memory public copies for the service tests, with the guards of the adapter's updates. The photos, their revisions,
 * their marks and their files are those of the photo repository it is made with; a test says which revision is live and
 * approved. Each writing call is recorded in order.
 */
public class InMemoryListingPhotoCopyRepository implements ListingPhotoCopyDomainRepository {

    /** What the adapter's row holds beside the copy. */
    public record Stored(PhotoCopy copy, Instant passDueAtOrNull, PhotoCopyErrorCode codeOrNull, Instant goneAtOrNull,
                         Instant createdAt) {
    }

    public record Failure(String listingId, PhotoCopyErrorCode code, int attempts, Instant at) {
    }

    private static final Comparator<Stored> BY_ID = Comparator.comparing(row -> row.copy().imageId());

    private final InMemoryListingPhotoRepository photos;
    private final Map<String, Stored> rows = new LinkedHashMap<>();
    private final Map<String, Map<Integer, PublicPhotoRow>> images = new LinkedHashMap<>();
    private final Map<String, Failure> failures = new LinkedHashMap<>();
    private final Map<String, Integer> approvedLive = new LinkedHashMap<>();
    private final List<String> calls;

    public InMemoryListingPhotoCopyRepository(InMemoryListingPhotoRepository photos) {
        this(photos, new ArrayList<>());
    }

    /** Records its calls in the list given, so a test sees them in order among those of other fakes. */
    public InMemoryListingPhotoCopyRepository(InMemoryListingPhotoRepository photos, List<String> calls) {
        this.photos = photos;
        this.calls = calls;
    }

    /** The listing's live revision, whose stored decision approved it. */
    public void approvedLive(String listingId, int revisionNo) {
        approvedLive.put(listingId, revisionNo);
    }

    /** The listing has no live revision, or one whose stored decision did not approve it. */
    public void nothingApprovedLive(String listingId) {
        approvedLive.remove(listingId);
    }

    /** The publication of the listing goes, and its image rows with it. */
    public void deletePublication(String listingId) {
        images.remove(listingId);
    }

    /** Stores a copy as if earlier steps had written it, without recording a call. */
    public void put(PhotoCopy copy, Instant passDueAtOrNull) {
        rows.put(copy.imageId(), new Stored(copy, passDueAtOrNull, null, null, copy.dueAt()));
    }

    public Stored stored(String imageId) {
        return rows.get(imageId);
    }

    public List<Stored> stored() {
        return List.copyOf(rows.values());
    }

    /** The failed photos by their id. */
    public Map<String, Failure> failures() {
        return Map.copyOf(failures);
    }

    public List<String> calls() {
        return List.copyOf(calls);
    }

    @Override
    public boolean anyNotGone() {
        return rows.values().stream().anyMatch(row -> row.copy().state() != PhotoCopyState.GONE);
    }

    @Override
    public boolean hasPhotoWork(String listingId) {
        calls.add("hasPhotoWork");
        return !findNotGone(listingId).isEmpty() || findApprovedLiveRevisionNo(listingId)
                .filter(revisionNo -> photos.entries().stream().anyMatch(entry -> entry.listingId().equals(listingId)
                        && entry.revisionNo() == revisionNo && !entry.removed())).isPresent();
    }

    @Override
    public Optional<Integer> findApprovedLiveRevisionNo(String listingId) {
        return Optional.ofNullable(approvedLive.get(listingId));
    }

    @Override
    public List<PhotoCopy> findNotGone(String listingId) {
        return copies(copy -> copy.listingId().equals(listingId) && copy.state() != PhotoCopyState.GONE,
                Comparator.comparing(Stored::createdAt).thenComparing(BY_ID), Integer.MAX_VALUE);
    }

    @Override
    public Set<String> findImageIdsWithRow(String listingId) {
        return images.getOrDefault(listingId, Map.of()).values().stream().map(PublicPhotoRow::imageId)
                .collect(Collectors.toSet());
    }

    @Override
    public Set<String> findFailedPhotoIds(String listingId) {
        return failures.entrySet().stream().filter(failure -> failure.getValue().listingId().equals(listingId))
                .map(Map.Entry::getKey).collect(Collectors.toSet());
    }

    @Override
    public void deleteImageRows(Collection<String> imageIds) {
        if (!imageIds.isEmpty()) {
            calls.add("deleteImageRows");
            images.values().forEach(rowsOf -> rowsOf.values().removeIf(row -> imageIds.contains(row.imageId())));
        }
    }

    /** The unique index: one attempt in progress or live copy a photo. */
    @Override
    public void insertAttempt(String imageId, String photoId, String listingId, int attemptNo, Instant dueAt,
                              Instant createdAt) {
        calls.add("insertAttempt");
        if (rows.containsKey(imageId) || rows.values().stream().map(Stored::copy)
                .anyMatch(copy -> copy.photoId().equals(photoId) && isActive(copy))) {
            throw new IllegalStateException("The photo has a copy, or the name is taken.");
        }
        rows.put(imageId, new Stored(new PhotoCopy(imageId, photoId, listingId, PhotoCopyState.COPYING, attemptNo, dueAt,
                null, null, null, null, null, 0), null, null, null, createdAt));
    }

    @Override
    public boolean beginRemoval(PhotoCopy read, Instant now, PhotoCopyErrorCode codeOrNull) {
        calls.add("beginRemoval");
        return update(read.imageId(), copy -> copy.state() == read.state() && isActive(copy)
                && Objects.equals(copy.leaseTokenOrNull(), read.leaseTokenOrNull()), row -> {
            PhotoCopy copy = row.copy();
            return new Stored(new PhotoCopy(copy.imageId(), copy.photoId(), copy.listingId(), PhotoCopyState.REMOVING,
                    copy.attemptNo(), copy.dueAt(), copy.leaseTokenOrNull(), copy.leaseUntilOrNull(), copy.liveAtOrNull(),
                    now, null, copy.removalFailures()), copy.wasLive() ? null : now,
                    codeOrNull == null ? row.codeOrNull() : codeOrNull, null, row.createdAt());
        });
    }

    @Override
    public Optional<PhotoCopy> claimDue(String token, Instant now, Instant until) {
        calls.add("claimDue");
        Optional<PhotoCopy> due = copies(copy -> copy.state() == PhotoCopyState.COPYING && copy.leaseTokenOrNull() == null
                && !copy.dueAt().isAfter(now), Comparator.<Stored, Instant>comparing(row -> row.copy().dueAt())
                .thenComparing(BY_ID), 1).stream().findFirst();
        due.ifPresent(copy -> update(copy.imageId(), any -> true, row -> with(row, new PhotoCopy(copy.imageId(),
                copy.photoId(), copy.listingId(), copy.state(), copy.attemptNo(), copy.dueAt(), token, until, null, null,
                null, copy.removalFailures()), null)));
        return due.map(copy -> rows.get(copy.imageId()).copy());
    }

    @Override
    public List<Source> findSources(String photoId) {
        return photos.variantsOf(photoId).stream().filter(variant -> variant.kind() != VariantKind.FULL)
                .sorted(Comparator.comparing(ListingPhotoVariant::kind))
                .map(variant -> new Source(variant.kind(), variant.attempt(), variant.sizeBytes(), variant.sha256()))
                .toList();
    }

    @Override
    public boolean putLive(String imageId, String token, Instant now) {
        calls.add("putLive");
        return update(imageId, copy -> copy.state() == PhotoCopyState.COPYING && token.equals(copy.leaseTokenOrNull())
                && copy.leaseUntilOrNull().isAfter(now), row -> {
            PhotoCopy copy = row.copy();
            return with(row, new PhotoCopy(copy.imageId(), copy.photoId(), copy.listingId(), PhotoCopyState.LIVE,
                    copy.attemptNo(), copy.dueAt(), copy.leaseTokenOrNull(), copy.leaseUntilOrNull(), now, null, null,
                    copy.removalFailures()), null);
        });
    }

    @Override
    public int linkImages(String listingId, int revisionNo, Collection<String> imageIds) {
        calls.add("linkImages");
        Map<Integer, PublicPhotoRow> ofListing = images.computeIfAbsent(listingId, key -> new TreeMap<>());
        int linked = 0;
        for (ReadyPhoto photo : photos.findReadyPhotos(listingId, revisionNo)) {
            Optional<PhotoCopy> live = rows.values().stream().map(Stored::copy)
                    .filter(copy -> copy.photoId().equals(photo.photoId()) && copy.state() == PhotoCopyState.LIVE
                            && imageIds.contains(copy.imageId())).findFirst();
            if (live.isEmpty() || photo.marked()) {
                continue;
            }
            ListingPhotoVariant preview = variant(photo.photoId(), VariantKind.PREVIEW);
            ListingPhotoVariant thumbnail = variant(photo.photoId(), VariantKind.THUMBNAIL);
            PublicPhotoRow former = ofListing.putIfAbsent(photo.place(), new PublicPhotoRow(live.get().imageId(),
                    photo.place(), photo.cover(), photo.label(), photo.captionOrNull(), photo.capturedOn(),
                    preview.width(), preview.height(), thumbnail.width(), thumbnail.height()));
            if (former != null) {
                throw new IllegalStateException("The place has an image row.");
            }
            linked++;
        }
        return linked;
    }

    @Override
    public void recordFailure(String photoId, String listingId, PhotoCopyErrorCode code, int attempts, Instant at) {
        calls.add("recordFailure");
        failures.put(photoId, new Failure(listingId, code, attempts, at));
    }

    /** An operator cleared the photo. */
    public void clearFailure(String photoId) {
        failures.remove(photoId);
    }

    @Override
    public List<PhotoCopy> findLapsed(Instant now, int limit) {
        return copies(copy -> copy.state() == PhotoCopyState.COPYING && copy.leaseEnded(now),
                Comparator.<Stored, Instant>comparing(row -> row.copy().leaseUntilOrNull()).thenComparing(BY_ID), limit);
    }

    @Override
    public List<PhotoCopy> findDuePasses(Instant now, int limit) {
        return rows.values().stream().filter(row -> isPass(row.copy()) && !row.passDueAtOrNull().isAfter(now))
                .sorted(Comparator.comparing(Stored::passDueAtOrNull).thenComparing(BY_ID)).limit(limit)
                .map(Stored::copy).toList();
    }

    @Override
    public boolean recordFirstPass(String imageId, Instant at, Instant secondDueAt) {
        calls.add("recordFirstPass");
        return update(imageId, copy -> isPass(copy) && copy.firstPassAtOrNull() == null, row -> {
            PhotoCopy copy = row.copy();
            return with(row, new PhotoCopy(copy.imageId(), copy.photoId(), copy.listingId(), copy.state(),
                    copy.attemptNo(), copy.dueAt(), copy.leaseTokenOrNull(), copy.leaseUntilOrNull(), null,
                    copy.removingAtOrNull(), at, copy.removalFailures()), secondDueAt);
        });
    }

    @Override
    public boolean closeAbandoned(String imageId, Instant at) {
        calls.add("closeAbandoned");
        return update(imageId, copy -> isPass(copy) && copy.firstPassAtOrNull() != null, row -> gone(row, at));
    }

    @Override
    public void postponePass(String imageId, Instant dueAt, PhotoCopyErrorCode code) {
        calls.add("postponePass");
        update(imageId, InMemoryListingPhotoCopyRepository::isPass, row -> failed(row, dueAt, code));
    }

    @Override
    public List<PhotoCopy> findLiveRemovals(String listingId, int limit) {
        return copies(copy -> copy.listingId().equals(listingId) && isLiveRemoval(copy),
                Comparator.<Stored, Instant>comparing(row -> row.copy().removingAtOrNull()).thenComparing(BY_ID), limit);
    }

    @Override
    public boolean hasLiveRemovals(String listingId) {
        return !findLiveRemovals(listingId, 1).isEmpty();
    }

    @Override
    public int markGone(Collection<String> imageIds, Instant at) {
        calls.add("markGone");
        return (int) imageIds.stream().filter(imageId -> update(imageId,
                InMemoryListingPhotoCopyRepository::isLiveRemoval, row -> gone(row, at))).count();
    }

    @Override
    public void recordRemovalFailure(Collection<String> imageIds, PhotoCopyErrorCode code) {
        calls.add("recordRemovalFailure " + code);
        imageIds.forEach(imageId -> update(imageId, InMemoryListingPhotoCopyRepository::isLiveRemoval,
                row -> failed(row, null, code)));
    }

    @Override
    public List<PhotoCopy> findByImageIds(Collection<String> imageIds) {
        return copies(copy -> imageIds.contains(copy.imageId()), BY_ID, Integer.MAX_VALUE);
    }

    @Override
    public List<String> findListingsWithActiveCopies(String afterListingIdOrNull, int limit) {
        return active().map(PhotoCopy::listingId).distinct().sorted()
                .filter(id -> afterListingIdOrNull == null || id.compareTo(afterListingIdOrNull) > 0).limit(limit).toList();
    }

    /** The label is the photo's at the time of the read, as the join gives it. */
    @Override
    public List<PublicPhotoRow> findPublicPhotos(String listingId) {
        calls.add("findPublicPhotos");
        return images.getOrDefault(listingId, Map.of()).values().stream().map(row -> {
            ListingPhoto photo = photos.stored(rows.get(row.imageId()).copy().photoId()).orElseThrow();
            return new PublicPhotoRow(row.imageId(), row.place(), row.cover(), photo.spaceLabel(), row.captionOrNull(),
                    row.capturedOn(), row.previewWidth(), row.previewHeight(), row.thumbnailWidth(), row.thumbnailHeight());
        }).toList();
    }

    private Stream<PhotoCopy> active() {
        return rows.values().stream().map(Stored::copy).filter(InMemoryListingPhotoCopyRepository::isActive);
    }

    private List<PhotoCopy> copies(Predicate<PhotoCopy> condition, Comparator<Stored> order, int limit) {
        return rows.values().stream().filter(row -> condition.test(row.copy())).sorted(order).limit(limit)
                .map(Stored::copy).toList();
    }

    private boolean update(String imageId, Predicate<PhotoCopy> guard, UnaryOperator<Stored> change) {
        Stored row = rows.get(imageId);
        if (row == null || !guard.test(row.copy())) {
            return false;
        }
        rows.put(imageId, change.apply(row));
        return true;
    }

    private ListingPhotoVariant variant(String photoId, VariantKind kind) {
        return photos.variantsOf(photoId).stream().filter(variant -> variant.kind() == kind).findFirst().orElseThrow();
    }

    private static Stored with(Stored row, PhotoCopy copy, Instant passDueAtOrNull) {
        return new Stored(copy, passDueAtOrNull, row.codeOrNull(), row.goneAtOrNull(), row.createdAt());
    }

    private static Stored gone(Stored row, Instant at) {
        PhotoCopy copy = row.copy();
        return new Stored(new PhotoCopy(copy.imageId(), copy.photoId(), copy.listingId(), PhotoCopyState.GONE,
                copy.attemptNo(), copy.dueAt(), copy.leaseTokenOrNull(), copy.leaseUntilOrNull(), copy.liveAtOrNull(),
                copy.removingAtOrNull(), copy.firstPassAtOrNull(), copy.removalFailures()), null, row.codeOrNull(), at,
                row.createdAt());
    }

    private static Stored failed(Stored row, Instant passDueAtOrNull, PhotoCopyErrorCode code) {
        PhotoCopy copy = row.copy();
        return new Stored(new PhotoCopy(copy.imageId(), copy.photoId(), copy.listingId(), copy.state(), copy.attemptNo(),
                copy.dueAt(), copy.leaseTokenOrNull(), copy.leaseUntilOrNull(), copy.liveAtOrNull(),
                copy.removingAtOrNull(), copy.firstPassAtOrNull(), copy.removalFailures() + 1), passDueAtOrNull, code,
                null, row.createdAt());
    }

    private static boolean isActive(PhotoCopy copy) {
        return copy.state() == PhotoCopyState.COPYING || copy.state() == PhotoCopyState.LIVE;
    }

    /** Never live and being removed: the worker's. */
    private static boolean isPass(PhotoCopy copy) {
        return copy.state() == PhotoCopyState.REMOVING && !copy.wasLive();
    }

    /** Was live and is being removed: the consumer's. */
    private static boolean isLiveRemoval(PhotoCopy copy) {
        return copy.state() == PhotoCopyState.REMOVING && copy.wasLive();
    }
}
