package vn.sunvibe.survey.core.application.shared.checklist;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vn.sunvibe.survey.core.application.exception.checklist.ChecklistRateLimitedException;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * The group saves of each user (SV-444): a bucket of {@link ChecklistSaveSettings#perMinute()} saves that fills again
 * evenly over a minute, shared by the seven groups of every checklist. A refused save and one that changes nothing
 * count too; a request whose JSON cannot be read as a save never comes here. In memory: each instance counts for itself
 * (SV-017), and a restart gives every user a full bucket. One entry per staff account that saved, so nothing is evicted.
 */
@Component
public class ChecklistSaveLimiter {

    private final long nanosPerSave;
    private final long nanosOfAFullBucket;
    private final LongSupplier nanoTime;
    /** Per user, the moment their bucket is full again. */
    private final Map<String, Long> fullAt = new ConcurrentHashMap<>();

    @Autowired
    public ChecklistSaveLimiter(ChecklistSaveSettings settings) {
        this(settings, System::nanoTime);
    }

    /** With a clock of the caller; it counts like {@link System#nanoTime()}, so only differences mean something. */
    public ChecklistSaveLimiter(ChecklistSaveSettings settings, LongSupplier nanoTime) {
        this.nanosPerSave = TimeUnit.MINUTES.toNanos(1) / settings.perMinute();
        this.nanosOfAFullBucket = nanosPerSave * settings.perMinute();
        this.nanoTime = nanoTime;
    }

    /**
     * Takes one save of the user.
     *
     * @throws ChecklistRateLimitedException 429 when the user has none left; it costs nothing
     */
    public void take(String userId) {
        long[] missing = {0};
        fullAt.compute(userId, (key, full) -> {
            long now = nanoTime.getAsLong();
            long used = full == null ? 0 : Math.max(0, full - now);
            missing[0] = used + nanosPerSave - nanosOfAFullBucket;
            return missing[0] > 0 ? full : Long.valueOf(now + used + nanosPerSave);
        });
        if (missing[0] > 0) {
            throw new ChecklistRateLimitedException(Math.ceilDiv(missing[0], TimeUnit.SECONDS.toNanos(1)));
        }
    }
}
