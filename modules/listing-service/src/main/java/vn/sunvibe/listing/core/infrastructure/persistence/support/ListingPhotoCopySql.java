package vn.sunvibe.listing.core.infrastructure.persistence.support;

/**
 * The native SQL of the public copies of listing photos (listing-publish E06-S14 spec 5.2 to 5.7), with named parameters
 * ({@code :name}). The states are literals, so the partial indexes of {@code listing_photo_copies} serve the reads of the
 * worker. Every time is a parameter: the database's own clock is never asked.
 */
public final class ListingPhotoCopySql {

    /**
     * The READY photos of a revision that were not removed from it, each with its place among them (spec 5.2): the one text
     * of this rule, for the convergence, the step to live, the link of a new publication and the preview. A marked photo
     * counts, because its copy may be live; a photo whose file never came does not. Parameters: listingId, revisionNo.
     */
    public static final String READY_PHOTOS = "SELECT m.photo_id,"
            + " ROW_NUMBER() OVER (ORDER BY m.position NULLS LAST, m.added_at, m.photo_id) AS place,"
            + " m.is_cover, p.space_label, p.caption, p.captured_on, p.barred_at IS NOT NULL AS marked"
            + " FROM listing_revision_photos m"
            + " JOIN listing_photos p ON p.id = m.photo_id AND p.listing_id = m.listing_id"
            + " WHERE m.listing_id = :listingId AND m.revision_no = :revisionNo AND m.removed_at IS NULL"
            + " AND p.status = 'READY'";

    /**
     * The image rows of a listing's live copies among those named (spec 5.5): the revision says the place, the cover and
     * the caption, the rows of the two private files their pixel sizes. A marked photo is not linked (spec 3.6).
     * Parameters: listingId, revisionNo, imageIds.
     */
    public static final String LINK_IMAGES = "INSERT INTO listing_publication_photos (listing_id, image_id, position,"
            + " is_cover, caption, captured_on, preview_width, preview_height, thumbnail_width, thumbnail_height)"
            + " SELECT c.listing_id, c.image_id, r.place, r.is_cover, r.caption, r.captured_on, v.width, v.height, t.width,"
            + " t.height FROM (" + READY_PHOTOS + ") r"
            + " JOIN listing_photo_copies c ON c.photo_id = r.photo_id AND c.listing_id = :listingId AND c.state = 'LIVE'"
            + " AND c.image_id IN (:imageIds)"
            + " JOIN listing_photo_variants v ON v.photo_id = r.photo_id AND v.variant = 'PREVIEW'"
            + " JOIN listing_photo_variants t ON t.photo_id = r.photo_id AND t.variant = 'THUMBNAIL'"
            + " WHERE NOT r.marked";

    /**
     * Takes the attempt due longest that nobody claimed. Every condition stands on the row that is locked, and again in
     * the update, so an attempt another claim has just taken is not taken twice (SV-093); one that another claim holds is
     * skipped for the next.
     */
    public static final String CLAIM = "UPDATE listing_photo_copies SET lease_token = :token, lease_until = :until"
            + " WHERE image_id = (SELECT image_id FROM listing_photo_copies"
            + " WHERE state = 'COPYING' AND lease_token IS NULL AND due_at <= :now"
            + " ORDER BY due_at, image_id LIMIT 1 FOR UPDATE SKIP LOCKED)"
            + " AND state = 'COPYING' AND lease_token IS NULL RETURNING *";

    /** The attempts and removals of a listing. */
    public static final String NOT_GONE = "SELECT * FROM listing_photo_copies"
            + " WHERE listing_id = :listingId AND state <> 'GONE' ORDER BY created_at, image_id";

    /** Whether the consumer of a listing's event has anything to compare. */
    public static final String PHOTO_WORK = "SELECT EXISTS (SELECT 1 FROM listing_photo_copies"
            + " WHERE listing_id = :listingId AND state <> 'GONE')"
            + " OR EXISTS (SELECT 1 FROM listing_revisions r JOIN listing_revision_photos m"
            + " ON m.listing_id = r.listing_id AND m.revision_no = r.revision_no AND m.removed_at IS NULL"
            + " WHERE r.listing_id = :listingId AND r.status = 'LIVE')";

    /** The failed photos of a listing, found through its photos, whose index is by listing. */
    public static final String FAILED_PHOTOS = "SELECT f.photo_id FROM listing_photos p"
            + " JOIN listing_photo_copy_failures f ON f.photo_id = p.id AND f.listing_id = p.listing_id"
            + " WHERE p.listing_id = :listingId";

    /** The passes over copies that never went live, the one due longest first. */
    public static final String DUE_PASSES = "SELECT * FROM listing_photo_copies"
            + " WHERE state = 'REMOVING' AND live_at IS NULL AND pass_due_at <= :now"
            + " ORDER BY pass_due_at, image_id LIMIT :limit";

    /** The copies of a listing that were live and are being removed. */
    public static final String LIVE_REMOVALS = "SELECT * FROM listing_photo_copies"
            + " WHERE listing_id = :listingId AND state = 'REMOVING' AND live_at IS NOT NULL"
            + " ORDER BY removing_at, image_id LIMIT :limit";

    /** The photos of a publication, each with the label of its photo (spec 5.6). */
    public static final String PUBLIC_PHOTOS = "SELECT i.image_id, i.position, i.is_cover, p.space_label, i.caption,"
            + " i.captured_on, i.preview_width, i.preview_height, i.thumbnail_width, i.thumbnail_height"
            + " FROM listing_publication_photos i JOIN listing_photo_copies c ON c.image_id = i.image_id"
            + " JOIN listing_photos p ON p.id = c.photo_id"
            + " WHERE i.listing_id = :listingId ORDER BY i.position";

    private ListingPhotoCopySql() {
    }
}
