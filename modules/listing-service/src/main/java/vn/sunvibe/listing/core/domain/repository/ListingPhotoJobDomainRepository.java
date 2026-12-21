package vn.sunvibe.listing.core.domain.repository;

import vn.sunvibe.listing.core.domain.model.photo.PhotoJobErrorCode;

import java.time.Instant;
import java.util.Optional;

/**
 * Repository Interface - the processing job of each listing photo (listing-publish E06-S12 spec 5.3, 5.4). A job waits
 * with a due time until it is done, once. Every change after the claim is one guarded update that answers whether it
 * changed the job; {@code false} tells a run that another run or the sweep has it.
 */
public interface ListingPhotoJobDomainRepository {

    /** The job of a photo that has just been received, due now. */
    void enqueue(String photoId, String uploadedBy, Instant now);

    /** Whether a claim could find work. */
    boolean existsDue(Instant now);

    /**
     * Takes one due job until {@code leaseUntil}: of the uploader served longest ago, one never served first, and of
     * theirs the one due longest. A job another claim holds is passed over.
     */
    Optional<PhotoJobClaim> claimNext(Instant now, String token, Instant leaseUntil);

    /** Moves the end of a lease that still runs. */
    boolean renew(String photoId, String token, Instant leaseUntil, Instant now);

    /** Leaves the job waiting until {@code dueAt}, with the reason and the limit hits so far. */
    boolean retry(String photoId, String token, Instant dueAt, PhotoJobErrorCode code, int limitHits, Instant now);

    /** The run ends its job. */
    boolean finish(String photoId, String token, PhotoJobErrorCode codeOrNull, Instant now);

    /** The sweep ends a waiting job, whoever holds it. */
    boolean close(String photoId, PhotoJobErrorCode code, Instant now);
}
