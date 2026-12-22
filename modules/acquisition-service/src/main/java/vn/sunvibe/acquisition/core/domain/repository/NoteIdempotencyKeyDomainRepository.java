package vn.sunvibe.acquisition.core.domain.repository;

import vn.sunvibe.acquisition.core.domain.model.idempotency.NoteIdempotencyRecord;

import java.time.Instant;
import java.util.Optional;

/**
 * Domain repository of the idempotency keys of lead notes. A key belongs to the user who sent it.
 */
public interface NoteIdempotencyKeyDomainRepository {

    Optional<NoteIdempotencyRecord> find(String userId, String key);

    void save(NoteIdempotencyRecord record);

    /**
     * Delete this key of this user when it was created before the cutoff. Returns how many were deleted: 0 when the
     * daily clean-up was first.
     */
    int deleteCreatedBefore(String userId, String key, Instant cutoff);

    /** Delete the keys created before the cutoff and return how many were deleted. */
    int deleteCreatedBefore(Instant cutoff);
}
