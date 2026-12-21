package vn.sunvibe.listing.core.infrastructure.persistence.adapter;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.sunvibe.listing.core.domain.exception.PhotoUploadKeyTakenException;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingPhotoEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingRevisionPhotoEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.mapper.manual.ListingEntityMapper;
import vn.sunvibe.listing.core.infrastructure.persistence.mapper.manual.ListingPhotoEntityMapper;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingHistoryJpaRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingPhotoJpaRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingRevisionPhotoJpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Repository Implementation - the photos of listings (listing-publish E06-S11 spec 5.4). Every change after the insert is
 * one guarded update whose row count is the answer, with its history row written only when it changed a row; no entity
 * stays managed, so a read after a lock or an update sees the stored row.
 */
@Service
@RequiredArgsConstructor
public class ListingPhotoRepositoryAdapter implements ListingPhotoDomainRepository {

    /** Spec 4.2 row 10b: an upload key is used once by an uploader. */
    private static final String UPLOAD_KEY_INDEX = "uq_listing_photos_upload_key";

    private final ListingPhotoJpaRepository photos;
    private final ListingRevisionPhotoJpaRepository memberships;
    private final ListingHistoryJpaRepository history;
    private final ListingPhotoEntityMapper mapper;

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
