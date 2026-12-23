package vn.sunvibe.listing.core.infrastructure.persistence.mapper.manual;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhotoVariant;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingPhotoEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingPhotoVariantEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingPhotoVariantKey;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingRevisionPhotoEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingRevisionPhotoKey;

/**
 * Manual Mapper - a listing's photo and its membership of a revision, both ways, and a processed copy to its row
 * (listing-publish E06-S11 spec 5.4, E06-S12 spec 5.4).
 */
@Component
public class ListingPhotoEntityMapper {

    public ListingPhotoEntity toEntity(ListingPhoto photo) {
        return ListingPhotoEntity.builder()
                .id(photo.id())
                .listingId(photo.listingId())
                .uploadedBy(photo.uploadedBy())
                .uploadKey(photo.uploadKey())
                .photographerId(photo.photographerId())
                .capturedOn(photo.capturedOn())
                .spaceLabel(photo.spaceLabel())
                .caption(photo.captionOrNull())
                .takenAtUnit(photo.takenAtUnit())
                .unitUnoccupied(photo.unitUnoccupied())
                .takenWhilePermitted(photo.takenWhilePermitted())
                .sizeBytes(photo.sizeBytes())
                .contentSha256(photo.contentSha256())
                .status(photo.status())
                .createdAt(photo.createdAt())
                .uploadDeadline(photo.uploadDeadline())
                .claimToken(photo.claimTokenOrNull())
                .claimedUntil(photo.claimedUntilOrNull())
                .receivedAt(photo.receivedAtOrNull())
                .quarantineKey(photo.quarantineKeyOrNull())
                .rejectionReason(photo.rejectionReasonOrNull())
                .finishedAt(photo.finishedAtOrNull())
                .build();
    }

    public ListingPhoto toPhoto(ListingPhotoEntity entity) {
        return ListingPhoto.load(entity.getId(), entity.getListingId(), entity.getUploadedBy(), entity.getUploadKey(),
                entity.getPhotographerId(), entity.getCapturedOn(), entity.getSpaceLabel(), entity.getCaption(),
                entity.isTakenAtUnit(), entity.isUnitUnoccupied(), entity.isTakenWhilePermitted(), entity.getSizeBytes(),
                entity.getContentSha256(), entity.getStatus(), entity.getCreatedAt(), entity.getUploadDeadline(),
                entity.getClaimToken(), entity.getClaimedUntil(), entity.getReceivedAt(), entity.getQuarantineKey(),
                entity.getRejectionReason(), entity.getFinishedAt());
    }

    public ListingPhotoVariantEntity toEntity(String photoId, ListingPhotoVariant variant) {
        return ListingPhotoVariantEntity.builder()
                .id(new ListingPhotoVariantKey(photoId, variant.kind()))
                .attempt(variant.attempt())
                .sha256(variant.sha256())
                .sizeBytes(variant.sizeBytes())
                .width(variant.width())
                .height(variant.height())
                .processorVersion(variant.processorVersion())
                .createdAt(variant.createdAt())
                .build();
    }

    public ListingRevisionPhotoEntity toEntity(RevisionPhotoEntry entry) {
        return ListingRevisionPhotoEntity.builder()
                .id(keyOf(entry.listingId(), entry.revisionNo(), entry.photoId()))
                .addedAt(entry.addedAt())
                .removedAt(entry.removedAtOrNull())
                .removedBy(entry.removedByOrNull())
                .position(entry.positionOrNull())
                .cover(entry.cover())
                .build();
    }

    public RevisionPhotoEntry toEntry(ListingRevisionPhotoEntity entity) {
        ListingRevisionPhotoKey key = entity.getId();
        return new RevisionPhotoEntry(key.getListingId(), key.getRevisionNo(), key.getPhotoId(), entity.getAddedAt(),
                entity.getRemovedAt(), entity.getRemovedBy(), entity.getPosition(), entity.isCover());
    }

    public ListingRevisionPhotoKey keyOf(String listingId, int revisionNo, String photoId) {
        return new ListingRevisionPhotoKey(listingId, revisionNo, photoId);
    }
}
