package vn.sunvibe.listing.core.infrastructure.persistence.support;

/**
 * The claim of the photo jobs (listing-publish E06-S12 spec 5.4), in one place so its race test runs the very text the
 * adapter runs. Named parameters ({@code :name}); the state is a literal, so the partial index idx_listing_photo_jobs_due
 * serves the read of the due jobs.
 */
public final class ListingPhotoJobSql {

    /** How many of the jobs due longest a claim chooses from. */
    public static final int CLAIM_WINDOW = 1000;

    /**
     * Takes the next due job: among the {@link #CLAIM_WINDOW} due longest, the first of the uploader served longest ago,
     * one never served before all others (S12-AC-9). The update writes last_run_at, which that order reads.
     *
     * <p>The state and the due time are asked of the locked row {@code j} and again in the update, not only in the list
     * of due jobs: a claim leaves its job PENDING, and a row changed after this statement began is read again under the
     * lock with the conditions on {@code j} alone (SV-093). A job another claim holds is skipped for the next one.
     */
    public static final String CLAIM_NEXT = "UPDATE listing_photo_jobs"
            + " SET lease_token = :token, attempts = attempts + 1, last_run_at = :now, due_at = :leaseUntil"
            + " WHERE photo_id = (SELECT j.photo_id FROM listing_photo_jobs j"
            + " WHERE j.photo_id IN (SELECT p.photo_id FROM listing_photo_jobs p"
            + " WHERE p.state = 'PENDING' AND p.due_at <= :now ORDER BY p.due_at, p.photo_id LIMIT " + CLAIM_WINDOW + ")"
            + " AND j.state = 'PENDING' AND j.due_at <= :now"
            + " ORDER BY (SELECT max(s.last_run_at) FROM listing_photo_jobs s WHERE s.uploaded_by = j.uploaded_by)"
            + " NULLS FIRST, j.due_at, j.photo_id"
            + " LIMIT 1 FOR UPDATE OF j SKIP LOCKED)"
            + " AND state = 'PENDING' AND due_at <= :now"
            + " RETURNING photo_id, uploaded_by, lease_token, attempts, limit_hits";

    private ListingPhotoJobSql() {
    }
}
