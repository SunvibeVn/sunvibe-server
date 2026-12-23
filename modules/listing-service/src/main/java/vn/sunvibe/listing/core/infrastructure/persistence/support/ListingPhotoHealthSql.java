package vn.sunvibe.listing.core.infrastructure.persistence.support;

/**
 * The statements on the one health row of the photo intake (listing-publish E06-S13 spec 5.4, 5.5). Named parameters
 * ({@code :name}); each write is one statement, so two instances may write at once.
 */
public final class ListingPhotoHealthSql {

    public static final String READ = "SELECT failure_seq, last_failure_at, last_sweep_ok_at, last_probe_ok_at,"
            + " last_worker_beat_at, intake_paused_since, pause_reason FROM listing_media_health WHERE id = 1";

    public static final String RECORD_FAILURE = "UPDATE listing_media_health"
            + " SET failure_seq = failure_seq + 1, last_failure_at = :now WHERE id = 1";

    /** The first time stays and the newest reason counts; it answers the reason of before, read behind the row's lock. */
    public static final String PAUSE = "WITH before AS (SELECT id, pause_reason FROM listing_media_health WHERE id = 1"
            + " FOR UPDATE)"
            + " UPDATE listing_media_health h SET failure_seq = h.failure_seq + 1, last_failure_at = :now,"
            + " intake_paused_since = COALESCE(h.intake_paused_since, :now), pause_reason = :reason"
            + " FROM before WHERE h.id = before.id RETURNING before.pause_reason";

    public static final String RECORD_PROBE_PASSED = "UPDATE listing_media_health SET last_probe_ok_at = :now WHERE id = 1";

    public static final String RECORD_BEAT = "UPDATE listing_media_health SET last_worker_beat_at = :now WHERE id = 1";

    /** The time of the sweep always, the end of the pause only for a clean one that saw every failure. */
    public static final String FINISH_SWEEP = "WITH before AS (SELECT id, intake_paused_since FROM listing_media_health"
            + " WHERE id = 1 FOR UPDATE)"
            + " UPDATE listing_media_health h SET last_sweep_ok_at = :now,"
            + " intake_paused_since = CASE WHEN :clean AND h.failure_seq = :failureSeqAtStart THEN NULL"
            + " ELSE h.intake_paused_since END,"
            + " pause_reason = CASE WHEN :clean AND h.failure_seq = :failureSeqAtStart THEN NULL ELSE h.pause_reason END"
            + " FROM before WHERE h.id = before.id"
            + " RETURNING before.intake_paused_since IS NOT NULL AND h.intake_paused_since IS NULL";

    private ListingPhotoHealthSql() {
    }
}
