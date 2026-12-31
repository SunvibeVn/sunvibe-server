package vn.sunvibe.listing.core.infrastructure.persistence.adapter;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.domain.exception.PhotoUploadKeyTakenException;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhotoVariant;
import vn.sunvibe.listing.core.domain.model.photo.PhotoArrangement;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingPhotoEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingPhotoVariantEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingRevisionPhotoEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.mapper.manual.ListingEntityMapper;
import vn.sunvibe.listing.core.infrastructure.persistence.mapper.manual.ListingPhotoEntityMapper;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingHistoryJpaRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingPhotoJpaRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingPhotoVariantJpaRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingRevisionPhotoJpaRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.support.ListingPhotoCopySql;

import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.stream.Collectors;

/**
 * Repository Implementation - the photos of listings (listing-publish E06-S11 spec 5.4, E06-S12 spec 5.4, E06-S13 spec
 * 5.4). Every change after the insert is one guarded update whose row count is the answer, with its history row or its
 * processed copies written only when it changed a row; an arrangement alone needs two. No entity stays managed, so a
 * read after a lock or an update sees the stored row.
 */
@Service
@RequiredArgsConstructor
public class ListingPhotoRepositoryAdapter implements ListingPhotoDomainRepository {

    /** Spec 4.2 row 10b: an upload key is used once by an uploader. */
    private static final String UPLOAD_KEY_INDEX = "uq_listing_photos_upload_key";

    private final ListingPhotoJpaRepository photos;
    private final ListingRevisionPhotoJpaRepository memberships;
    private final ListingPhotoVariantJpaRepository variants;
    private final ListingHistoryJpaRepository history;
    private final ListingPhotoEntityMapper mapper;
    private final NamedParameterJdbcTemplate jdbc;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public Optional<ListingPhoto> findByUploadKey(String uploadedBy, String uploadKey) {
        return photos.findByUploadedByAndUploadKey(uploadedBy, uploadKey).map(this::detachedPhoto);
    }

    @Override
    public Optional<ListingPhoto> findInListing(String listingId, String photoId) {
        return photos.findByIdAndListingId(photoId, listingId).map(this::detachedPhoto);
    }

    @Override
    public Optional<ListingPhoto> findHeld(String listingId, String photoId) {
        return photos.findHeld(listingId, photoId).map(this::detachedPhoto);
    }

    @Override
    public Optional<RevisionPhotoEntry> findMembership(String listingId, int revisionNo, String photoId) {
        return memberships.findById(mapper.keyOf(listingId, revisionNo, photoId)).map(this::detachedEntry);
    }

    @Override
    public Optional<RevisionPhotoEntry> findFirstMembership(String listingId, String photoId) {
        return memberships.findFirstByIdPhotoIdAndIdListingIdOrderByIdRevisionNoAsc(photoId, listingId)
                .map(this::detachedEntry);
    }

    @Override
    public List<Member> findMembers(String listingId, int revisionNo) {
        return memberships.findMembers(listingId, revisionNo).stream()
                .map(row -> new Member(detachedEntry((ListingRevisionPhotoEntity) row[0]),
                        detachedPhoto((ListingPhotoEntity) row[1])))
                .toList();
    }

    /**
     * The old cover first, then every place and the cover in one statement over at most as many bound pairs as a
     * revision has photos; it runs beside the persistence context, so what is pending there is flushed before.
     */
    @Override
    public void arrange(String listingId, int revisionNo, PhotoArrangement arrangement, ListingHistoryEntry entry) {
        entityManager.flush();
        memberships.clearOtherCover(listingId, revisionNo, arrangement.coverPhotoIdOrNull());
        List<String> photoIds = arrangement.photoIds();
        MapSqlParameterSource parameters = new MapSqlParameterSource("listingId", listingId)
                .addValue("revisionNo", revisionNo)
                .addValue("coverPhotoId", arrangement.coverPhotoIdOrNull(), Types.VARCHAR);
        StringJoiner places = new StringJoiner(", ");
        for (int index = 0; index < photoIds.size(); index++) {
            places.add("(:photo" + index + ", :place" + index + ")");
            parameters.addValue("photo" + index, photoIds.get(index)).addValue("place" + index, index + 1);
        }
        int placed = jdbc.update("UPDATE listing_revision_photos m"
                + " SET position = arranged.place, is_cover = (m.photo_id IS NOT DISTINCT FROM :coverPhotoId)"
                + " FROM (VALUES " + places + ") AS arranged (photo_id, place)"
                + " WHERE m.listing_id = :listingId AND m.revision_no = :revisionNo AND m.removed_at IS NULL"
                + " AND m.photo_id = arranged.photo_id", parameters);
        if (placed != photoIds.size()) {
            throw new IllegalStateException("The arrangement names a photo the revision does not hold.");
        }
        writeHistory(listingId, entry);
    }

    @Override
    public int countLive(String listingId, int revisionNo, Instant now) {
        return photos.countLive(listingId, revisionNo, now);
    }

    /** Refused without a transaction: the database would release the lock at once and guard nothing. */
    @Override
    public void lockUploader(String uploadedBy) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The uploader's lock needs an active transaction.");
        }
        photos.lockUploader(uploadedBy);
    }

    @Override
    public int countCreatedSince(String uploadedBy, Instant since) {
        return photos.countCreatedSince(uploadedBy, since);
    }

    @Override
    public Optional<Instant> oldestCreatedSince(String uploadedBy, Instant since) {
        return photos.findOldestCreatedSince(uploadedBy, since);
    }

    @Override
    public int countLiveClaims(String uploadedBy, Instant now) {
        return photos.countLiveClaims(uploadedBy, now);
    }

    @Override
    public Optional<Instant> earliestClaimEnd(String uploadedBy, Instant now) {
        return photos.findEarliestClaimEnd(uploadedBy, now);
    }

    /** The photo flushed first: its upload key is refused here, and the membership's foreign key needs its row. */
    @Override
    public void insert(ListingPhoto photo, RevisionPhotoEntry entry) {
        ListingPhotoEntity saved;
        try {
            saved = photos.saveAndFlush(mapper.toEntity(photo));
        } catch (DataIntegrityViolationException e) {
            if (ListingRepositoryAdapter.violates(e, UPLOAD_KEY_INDEX)) {
                throw new PhotoUploadKeyTakenException(e);
            }
            throw e;
        }
        ListingRevisionPhotoEntity member = memberships.saveAndFlush(mapper.toEntity(entry));
        entityManager.detach(saved);
        entityManager.detach(member);
    }

    @Override
    public boolean claim(String photoId, String token, Instant now, Instant until) {
        return photos.claim(photoId, token, now, until) == 1;
    }

    @Override
    public boolean markReceived(String listingId, String photoId, String token, Instant receivedAt,
                                String quarantineKey, ListingHistoryEntry entry) {
        if (photos.markReceived(listingId, photoId, token, receivedAt, quarantineKey) == 0) {
            return false;
        }
        writeHistory(listingId, entry);
        return true;
    }

    @Override
    public boolean release(String photoId, String token) {
        return photos.release(photoId, token) == 1;
    }

    @Override
    public boolean markRemoved(String listingId, int revisionNo, String photoId, String removedBy, Instant removedAt,
                               ListingHistoryEntry entryOrNull) {
        if (memberships.markRemoved(listingId, revisionNo, photoId, removedBy, removedAt) == 0) {
            return false;
        }
        if (entryOrNull != null) {
            writeHistory(listingId, entryOrNull);
        }
        return true;
    }

    @Override
    public boolean bar(String photoId, String barredBy, Instant barredAt) {
        return photos.bar(photoId, barredBy, barredAt) == 1;
    }

    @Override
    public boolean isContentBarred(String contentSha256) {
        return photos.isContentBarred(contentSha256);
    }

    /** The memberships in one statement; each photo's mark is a guarded update that keeps an earlier one. */
    @Override
    public void markNotAccepted(String listingId, int revisionNo, List<String> photoIds, String reviewerId, Instant at) {
        if (memberships.markNotAccepted(listingId, revisionNo, photoIds) != photoIds.size()) {
            throw new IllegalStateException("The return names a photo the revision does not hold.");
        }
        photoIds.forEach(photoId -> photos.bar(photoId, reviewerId, at));
    }

    @Override
    public List<String> findNotAccepted(String listingId, int revisionNo) {
        return memberships.findNotAccepted(listingId, revisionNo);
    }

    @Override
    public Optional<ListingPhoto> find(String photoId) {
        return photos.findById(photoId).map(this::detachedPhoto);
    }

    /** Refused without a transaction, as {@link #lockUploader} is. */
    @Override
    public void lockContent(String contentSha256) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The content's lock needs an active transaction.");
        }
        photos.lockContent(contentSha256);
    }

    @Override
    public List<String> findUnitsHoldingContent(String contentSha256, String exceptUnitId) {
        return photos.findUnitsHoldingContent(contentSha256, exceptUnitId);
    }

    /** The copies are persisted, not merged: a row that exists already is refused and never written over. */
    @Override
    public boolean finishReady(String photoId, Instant finishedAt, List<ListingPhotoVariant> newVariants) {
        if (photos.finish(photoId, PhotoStatus.READY, null, finishedAt) == 0) {
            return false;
        }
        List<ListingPhotoVariantEntity> rows = newVariants.stream().map(variant -> mapper.toEntity(photoId, variant))
                .toList();
        rows.forEach(entityManager::persist);
        entityManager.flush();
        rows.forEach(entityManager::detach);
        return true;
    }

    @Override
    public boolean finishRejected(String photoId, PhotoRejectionReason reason, Instant finishedAt) {
        return photos.finish(photoId, PhotoStatus.REJECTED, reason, finishedAt) == 1;
    }

    @Override
    public boolean finishFailed(String photoId, Instant finishedAt) {
        return photos.finish(photoId, PhotoStatus.FAILED, null, finishedAt) == 1;
    }

    @Override
    public List<ReceivedSource> findReceivedBefore(Instant before, int limit) {
        return photos.findReceivedBefore(before, limit).stream()
                .map(row -> new ReceivedSource(row.getPhotoId(), row.getQuarantineKey()))
                .toList();
    }

    /** One read by the photo ids of the keys; a photo needs one object, and the key asked for must be that one. */
    @Override
    public Set<String> findWaitingSourceKeys(Collection<String> keys, Instant now) {
        Set<String> photoIds = keys.stream().flatMap(key -> PhotoObjectKeys.sourceOf(key).stream())
                .map(PhotoObjectKeys.SourceObject::photoId).collect(Collectors.toSet());
        if (photoIds.isEmpty()) {
            return Set.of();
        }
        Set<String> needed = photos.findNeededSources(photoIds, now).stream()
                .map(row -> row.getQuarantineKey() != null ? row.getQuarantineKey()
                        : PhotoObjectKeys.source(row.getPhotoId(), row.getClaimToken()))
                .collect(Collectors.toSet());
        return keys.stream().filter(needed::contains).collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public Set<String> findSettledPhotoIds(Collection<String> photoIds) {
        return photoIds.isEmpty() ? Set.of() : Set.copyOf(photos.findSettledIds(photoIds));
    }

    @Override
    public Set<String> findFailedAfter(Collection<String> photoIds, Instant after) {
        return photoIds.isEmpty() ? Set.of() : Set.copyOf(photos.findFailedIdsAfter(photoIds, after));
    }

    @Override
    public Set<StoredVariant> findVariantKeysOf(Collection<String> photoIds) {
        return photoIds.isEmpty() ? Set.of() : Set.copyOf(variants.findKeysOf(photoIds));
    }

    @Override
    public List<ReadyPhoto> findReadyPhotos(String listingId, int revisionNo) {
        return jdbc.query(ListingPhotoCopySql.READY_PHOTOS + " ORDER BY place",
                new MapSqlParameterSource("listingId", listingId).addValue("revisionNo", revisionNo),
                (row, number) -> new ReadyPhoto(row.getString("photo_id"), row.getInt("place"), row.getBoolean("is_cover"),
                        SpaceLabel.valueOf(row.getString("space_label")), row.getString("caption"),
                        row.getObject("captured_on", LocalDate.class), row.getBoolean("marked")));
    }

    private void writeHistory(String listingId, ListingHistoryEntry entry) {
        entityManager.detach(history.saveAndFlush(ListingEntityMapper.toHistoryEntity(listingId, entry)));
    }

    private ListingPhoto detachedPhoto(ListingPhotoEntity entity) {
        entityManager.detach(entity);
        return mapper.toPhoto(entity);
    }

    private RevisionPhotoEntry detachedEntry(ListingRevisionPhotoEntity entity) {
        entityManager.detach(entity);
        return mapper.toEntry(entity);
    }
}
