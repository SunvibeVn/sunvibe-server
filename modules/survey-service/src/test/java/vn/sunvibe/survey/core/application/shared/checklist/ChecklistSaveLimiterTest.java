package vn.sunvibe.survey.core.application.shared.checklist;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import vn.sunvibe.survey.core.application.exception.checklist.ChecklistRateLimitedException;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** SV-444: sixty group saves at once and one more each second, per user. */
class ChecklistSaveLimiterTest {

    private static final String A = "01JSALEAAAAAAAAAAAAAAAAAAA";
    private static final String B = "01JSALEBBBBBBBBBBBBBBBBBBB";

    private long nanos;
    private ChecklistSaveLimiter limiter = limiter(60);

    @Test
    void take_theWholeMinuteAtOnce_thenOneMoreEachSecond() {
        assertEquals(60, takes(A, 100));
        assertEquals(1, retryAfter(A));

        pass(999);
        assertEquals(1, retryAfter(A));
        pass(1);
        assertEquals(1, takes(A, 5));
        pass(3_000);
        assertEquals(3, takes(A, 5));
    }

    @Test
    void take_aRefusedSaveCostsNothing() {
        takes(A, 60);
        for (int i = 0; i < 500; i++) {
            retryAfter(A);
        }

        pass(1_000);

        assertEquals(1, takes(A, 5));
    }

    @Test
    void take_afterALongPause_givesNoMoreThanOneMinute() {
        takes(A, 60);
        pass(TimeUnit.DAYS.toMillis(2));

        assertEquals(60, takes(A, 100));
    }

    @Test
    void take_oneUserDoesNotUseTheSavesOfAnother() {
        takes(A, 60);

        assertEquals(60, takes(B, 100));
    }

    @Test
    void take_smallerLimit_saysHowLongToWait() {
        limiter = limiter(4);

        assertEquals(4, takes(A, 10));
        assertEquals(15, retryAfter(A));
        pass(14_001);
        assertEquals(1, retryAfter(A));
    }

    /** System.nanoTime may be negative and may pass the largest long; only differences count. */
    @ParameterizedTest
    @ValueSource(longs = {Long.MIN_VALUE, -1, 0, Long.MAX_VALUE - 5_000_000_000L})
    void take_startOfTheClock_doesNotMatter(long start) {
        nanos = start;

        assertEquals(60, takes(A, 100));
        pass(10_000);
        assertEquals(10, takes(A, 100));
    }

    @Test
    void take_manyAtOnce_givesExactlyTheLimit() {
        AtomicInteger taken = new AtomicInteger();

        IntStream.range(0, 2_000).parallel().forEach(i -> taken.addAndGet(takes(A, 1)));

        assertEquals(60, taken.get());
    }

    @Test
    void settings_belowOne_areRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ChecklistSaveSettings(0));
        assertDoesNotThrow(() -> new ChecklistSaveSettings(1));
    }

    private ChecklistSaveLimiter limiter(int perMinute) {
        return new ChecklistSaveLimiter(new ChecklistSaveSettings(perMinute), () -> nanos);
    }

    private void pass(long millis) {
        nanos += TimeUnit.MILLISECONDS.toNanos(millis);
    }

    private int takes(String userId, int tries) {
        int taken = 0;
        for (int i = 0; i < tries; i++) {
            try {
                limiter.take(userId);
                taken++;
            } catch (ChecklistRateLimitedException e) {
                // counted by its absence
            }
        }
        return taken;
    }

    private long retryAfter(String userId) {
        return assertThrows(ChecklistRateLimitedException.class, () -> limiter.take(userId)).getRetryAfterSeconds();
    }
}
