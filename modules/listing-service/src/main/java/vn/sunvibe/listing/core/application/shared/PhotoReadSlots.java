package vn.sunvibe.listing.core.application.shared;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.exception.PhotoRateLimitedException;
import vn.sunvibe.listing.core.application.exception.PhotoServerBusyException;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/**
 * The images this instance sends at a time, and one user of it (ADR-011 decision 2; listing-publish E06-S13 spec 3.8,
 * 5.6). A place is never waited for. It is held in memory, so the bound of a user is one per instance.
 */
@Component
public class PhotoReadSlots {

    public static final int READS_PER_USER = 6;
    public static final int READS_PER_INSTANCE = 32;

    /** A place is free again within seconds: an image is sent in well under its deadline. */
    private static final long RETRY_AFTER_SECONDS = 2;

    private final Semaphore instance = new Semaphore(READS_PER_INSTANCE);
    /** Who reads now, and how many images; a user without a read has no entry. */
    private final Map<String, Integer> perUser = new ConcurrentHashMap<>();

    /**
     * Takes a place, which the caller closes. A refusal keeps nothing.
     *
     * @throws PhotoRateLimitedException {@code concurrency}: the user has all their places
     * @throws PhotoServerBusyException  the instance has given all of its own
     */
    public Slot take(String userId) {
        if (!takeOfUser(userId)) {
            throw new PhotoRateLimitedException("concurrency", RETRY_AFTER_SECONDS);
        }
        if (!instance.tryAcquire()) {
            releaseOfUser(userId);
            throw new PhotoServerBusyException();
        }
        return new Slot(userId);
    }

    private boolean takeOfUser(String userId) {
        boolean[] taken = {false};
        perUser.compute(userId, (user, countOrNull) -> {
            int count = countOrNull == null ? 0 : countOrNull;
            if (count >= READS_PER_USER) {
                return count;
            }
            taken[0] = true;
            return count + 1;
        });
        return taken[0];
    }

    private void releaseOfUser(String userId) {
        perUser.computeIfPresent(userId, (user, count) -> count <= 1 ? null : count - 1);
    }

    /** One place of a user and of the instance; closing it again changes nothing. */
    public final class Slot implements AutoCloseable {

        private final String userId;
        private boolean closed;

        private Slot(String userId) {
            this.userId = userId;
        }

        @Override
        public synchronized void close() {
            if (closed) {
                return;
            }
            closed = true;
            instance.release();
            releaseOfUser(userId);
        }
    }
}
