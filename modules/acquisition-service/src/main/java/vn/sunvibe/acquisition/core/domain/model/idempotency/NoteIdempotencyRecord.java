package vn.sunvibe.acquisition.core.domain.model.idempotency;

import java.time.Duration;
import java.time.Instant;

/**
 * Remembers which history entry an {@code Idempotency-Key} of a staff member produced and a hash of the request, so a
 * note sent again is answered with the first one and a key reused for another request is refused (SV-245). The key
 * belongs to its user: the same text sent by someone else is another key. Technical data, not lead data.
 */
public record NoteIdempotencyRecord(String userId, String key, String requestHash, long activityId,
                                    Instant createdAt) {

    /**
     * True when the record is more than {@code age} old at {@code now}; such a key may be used again.
     */
    public boolean isOlderThan(Duration age, Instant now) {
        return createdAt.plus(age).isBefore(now);
    }

    /** The key and the hash of a staff text: never print them. */
    @Override
    public String toString() {
        return "NoteIdempotencyRecord[hidden]";
    }
}
