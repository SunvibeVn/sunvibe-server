package vn.sunvibe.listing.core.infrastructure.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingRevisionPhotoEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingRevisionPhotoKey;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Spring Data JPA Repository - the photos' memberships of revisions (listing-publish E06-S11 spec 5.4). */
public interface ListingRevisionPhotoJpaRepository
        extends JpaRepository<ListingRevisionPhotoEntity, ListingRevisionPhotoKey> {

    /** The photo's membership of the lowest numbered revision; on idx_listing_revision_photos_photo. */
    Optional<ListingRevisionPhotoEntity> findFirstByIdPhotoIdAndIdListingIdOrderByIdRevisionNoAsc(String photoId,
                                                                                                  String listingId);

    /**
     * Each membership not removed (0) with its photo (1), in the Sale's order, those without a place last by (added
     * time, photo id); one statement.
     */
    @Query("select m, p from ListingRevisionPhotoEntity m join ListingPhotoEntity p on p.id = m.id.photoId"
            + " where m.id.listingId = :listingId and m.id.revisionNo = :revisionNo and m.removedAt is null"
            + " order by m.position nulls last, m.addedAt, m.id.photoId")
    List<Object[]> findMembers(@Param("listingId") String listingId, @Param("revisionNo") int revisionNo);

    /**
     * Takes the cover off the revision's photo that has it and is not the one given (none given: off any). A statement
     * of its own before the new cover is written: uq_listing_revision_photos_cover is checked row by row.
     */
    @Modifying
    @Query(value = "UPDATE listing_revision_photos SET is_cover = FALSE"
            + " WHERE listing_id = :listingId AND revision_no = :revisionNo AND removed_at IS NULL AND is_cover"
            + " AND photo_id IS DISTINCT FROM CAST(:coverPhotoId AS VARCHAR)", nativeQuery = true)
    int clearOtherCover(@Param("listingId") String listingId, @Param("revisionNo") int revisionNo,
                        @Param("coverPhotoId") String coverPhotoIdOrNull);

    /** Takes the photo out of the revision once; answers the rows written (0 or 1). */
    @Modifying
    @Query(value = "UPDATE listing_revision_photos SET removed_at = :removedAt, removed_by = :removedBy"
            + " WHERE listing_id = :listingId AND revision_no = :revisionNo AND photo_id = :photoId"
            + " AND removed_at IS NULL", nativeQuery = true)
    int markRemoved(@Param("listingId") String listingId, @Param("revisionNo") int revisionNo,
                    @Param("photoId") String photoId, @Param("removedBy") String removedBy,
                    @Param("removedAt") Instant removedAt);

    /** Keeps the photos a return named, those the revision still holds; answers the rows written. */
    @Modifying
    @Query(value = "UPDATE listing_revision_photos SET not_accepted = TRUE"
            + " WHERE listing_id = :listingId AND revision_no = :revisionNo AND photo_id IN (:photoIds)"
            + " AND removed_at IS NULL", nativeQuery = true)
    int markNotAccepted(@Param("listingId") String listingId, @Param("revisionNo") int revisionNo,
                        @Param("photoIds") Collection<String> photoIds);

    /** The ids of the photos a return named, in the order of {@link #findMembers}. */
    @Query("select m.id.photoId from ListingRevisionPhotoEntity m"
            + " where m.id.listingId = :listingId and m.id.revisionNo = :revisionNo and m.notAccepted = true"
            + " order by m.position nulls last, m.addedAt, m.id.photoId")
    List<String> findNotAccepted(@Param("listingId") String listingId, @Param("revisionNo") int revisionNo);
}
