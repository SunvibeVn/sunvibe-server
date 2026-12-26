package vn.sunvibe.survey.core.application.shared.checklist;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vn.sunvibe.shared.logging.CorrelationId;
import vn.sunvibe.survey.core.application.exception.checklist.ChecklistRateLimitedException;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * The group saves of each user (SV-444), those of the seven groups of every checklist together. A bucket of
 * {@link ChecklistSaveSettings#perMinute()} saves fills again evenly over a minute, and at most
 * {@link ChecklistSaveSettings#inProgress()} of them are in progress at the same time. A save that is then refused and
 * one that changes nothing count too, a 429 of this class does not; a request whose JSON cannot be read as a save never
 * comes here. In memory: each instance counts for itself (SV-017), and a restart gives every user a full bucket. One
 * entry per staff account that saved, so nothing is evicted.
 */
@Component
public class ChecklistSaveLimiter {

    private static final Logger log = LoggerFactory.getLogger(ChecklistSaveLimiter.class);
    /** A save in progress mostly ends within seconds; each of its waits for a lock has a limit. */
    private static final long RETRY_AFTER_ONE_IN_PROGRESS_SECONDS = 2;

    private final int perMinute;
    private final long nanosPerSave;
    private final long nanosOfAFullBucket;
    private final int mostInProgress;
    private final LongSupplier nanoTime;
    private final Map<String, Saves> perUser = new ConcurrentHashMap<>();

    /** The moment the bucket of a user is full again, and their saves in progress. */
    private record Saves(long fullAt, int inProgress) {
    }

    @Autowired
    public ChecklistSaveLimiter(ChecklistSaveSettings settings) {
        this(settings, System::nanoTime);
    }

    /** With a clock of the caller; it counts like {@link System#nanoTime()}, so only differences mean something. */
    public ChecklistSaveLimiter(ChecklistSaveSettings settings, LongSupplier nanoTime) {
        this.perMinute = settings.perMinute();
        this.nanosPerSave = TimeUnit.MINUTES.toNanos(1) / settings.perMinute();
        this.nanosOfAFullBucket = nanosPerSave * settings.perMinute();
        this.mostInProgress = settings.inProgress();
        this.nanoTime = nanoTime;
    }

    /**
     * Takes one save of the user, in progress until the lease is closed.
     *
     * @throws ChecklistRateLimitedException 429 when the user has none left or too many in progress; it costs nothing
     */
    public Lease take(String userId) {
        long[] retryAfterSeconds = {0};
        boolean[] noneLeft = {false};
        perUser.compute(userId, (key, saves) -> {
            long now = nanoTime.getAsLong();
            long used = saves == null ? 0 : Math.max(0, saves.fullAt() - now);
            int inProgress = saves == null ? 0 : saves.inProgress();
            long missing = used + nanosPerSave - nanosOfAFullBucket;
            if (missing > 0) {
                noneLeft[0] = true;
                retryAfterSeconds[0] = Math.ceilDiv(missing, TimeUnit.SECONDS.toNanos(1));
                return saves;
            }
            if (inProgress >= mostInProgress) {
                retryAfterSeconds[0] = RETRY_AFTER_ONE_IN_PROGRESS_SECONDS;
                return saves;
            }
            return new Saves(now + used + nanosPerSave, inProgress + 1);
        });
        if (retryAfterSeconds[0] > 0) {
            if (noneLeft[0]) {
                log.warn("A checklist save was refused: its user has none left of {} a minute (correlationId={})", perMinute,
                        CorrelationId.current());
            } else {
                log.warn("A checklist save was refused: its user has {} in progress, the most allowed (correlationId={})",
                        mostInProgress, CorrelationId.current());
            }
            throw new ChecklistRateLimitedException(retryAfterSeconds[0]);
        }
        return new Lease(userId);
    }

    /** One save in progress; closing it ends it, once. */
    public final class Lease implements AutoCloseable {

        private final String userId;
        private final AtomicBoolean closed = new AtomicBoolean();

        private Lease(String userId) {
            this.userId = userId;
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                perUser.computeIfPresent(userId, (key, saves) -> new Saves(saves.fullAt(), saves.inProgress() - 1));
            }
        }
    }
}
