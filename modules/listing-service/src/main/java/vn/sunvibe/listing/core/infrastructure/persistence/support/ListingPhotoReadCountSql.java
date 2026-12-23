package vn.sunvibe.listing.core.infrastructure.persistence.support;

/**
 * The statements on the hourly counts of opened photo images (listing-publish E06-S13 spec 5.4). Named parameters
 * ({@code :name}); the number of rows changed is the answer.
 */
public final class ListingPhotoReadCountSql {

    /** The limit is asked of the locked row, so of two reads at once only one takes the last place. No row: over it. */
    public static final String COUNT = "INSERT INTO listing_photo_read_counts AS c (user_id, hour_start, kind, reads)"
            + " VALUES (:userId, :hourStart, :kind, 1)"
            + " ON CONFLICT (user_id, hour_start, kind) DO UPDATE SET reads = c.reads + 1 WHERE c.reads < :limit";

    /** One row: the first refusal of this hour. */
    public static final String MARK_REFUSED = "UPDATE listing_photo_read_counts SET refused_at = :now"
            + " WHERE user_id = :userId AND hour_start = :hourStart AND kind = :kind AND refused_at IS NULL";

    public static final String PURGE_BEFORE = "DELETE FROM listing_photo_read_counts WHERE hour_start < :hourStart";

    private ListingPhotoReadCountSql() {
    }
}
