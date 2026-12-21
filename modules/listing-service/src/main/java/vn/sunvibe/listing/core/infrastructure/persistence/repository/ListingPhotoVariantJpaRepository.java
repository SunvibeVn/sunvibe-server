package vn.sunvibe.listing.core.infrastructure.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingPhotoVariantEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingPhotoVariantKey;

import java.util.Collection;
import java.util.List;

/** Spring Data JPA Repository - the processed copies of the photos (listing-publish E06-S12 spec 5.4). */
public interface ListingPhotoVariantJpaRepository
        extends JpaRepository<ListingPhotoVariantEntity, ListingPhotoVariantKey> {

    /** On the primary key. */
    @Query("select new vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository$StoredVariant("
            + "v.id.photoId, v.attempt, v.id.kind) from ListingPhotoVariantEntity v where v.id.photoId in :photoIds")
    List<ListingPhotoDomainRepository.StoredVariant> findKeysOf(@Param("photoIds") Collection<String> photoIds);
}
