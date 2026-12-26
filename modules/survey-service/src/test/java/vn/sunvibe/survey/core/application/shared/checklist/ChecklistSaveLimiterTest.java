package vn.sunvibe.survey.core.application.shared.checklist;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import vn.sunvibe.survey.core.application.exception.checklist.ChecklistRateLimitedException;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SV-444: sixty group saves at once and one more each second, and four in progress at the same time, per user. */
@ExtendWith(OutputCaptureExtension.class)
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
    void take_fourInProgress_theFifthWaitsForOneToEnd() {
        List<ChecklistSaveLimiter.Lease> open = open(A, 4);

        assertEquals(2, retryAfter(A));
        limiter.take(B).close();
        open.get(0).close();
        ChecklistSaveLimiter.Lease again = limiter.take(A);
        assertEquals(2, retryAfter(A));

        open.get(0).close();
        assertEquals(2, retryAfter(A), "a second close of one save ends no other");
        again.close();
        open.forEach(ChecklistSaveLimiter.Lease::close);
        assertEquals(4, open(A, 4).size());
    }

    /** Four saves in progress, then many refused: 56 of the sixty are left. */
    @Test
    void take_refusedForTheSavesInProgress_costsNothingOfTheMinute() {
        List<ChecklistSaveLimiter.Lease> open = open(A, 4);
        for (int i = 0; i < 100; i++) {
            retryAfter(A);
        }

        open.forEach(ChecklistSaveLimiter.Lease::close);

        assertEquals(56, takes(A, 100));
    }

    /** A save refused for the minute is not in progress. */
    @Test
    void take_refusedForTheMinute_isNotInProgress() {
        takes(A, 60);
        for (int i = 0; i < 10; i++) {
            retryAfter(A);
        }
        pass(4_000);

        assertEquals(4, open(A, 4).size());
    }

    @Test
    void take_manyThreads_neverMoreThanFourInProgress() {
        limiter = limiter(100_000);
        AtomicInteger inProgress = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();

        IntStream.range(0, 5_000).parallel().forEach(i -> {
            try (ChecklistSaveLimiter.Lease lease = limiter.take(A)) {
                most.accumulateAndGet(inProgress.incrementAndGet(), Math::max);
                LockSupport.parkNanos(20_000);
                inProgress.decrementAndGet();
            } catch (ChecklistRateLimitedException e) {
                // the others hold the four
            }
        });

        assertTrue(most.get() <= 4, "at most " + most.get());
        assertEquals(4, open(A, 4).size());
    }

    @Test
    void take_manyAtOnce_givesExactlyTheLimit() {
        AtomicInteger taken = new AtomicInteger();

        limiter = new ChecklistSaveLimiter(new ChecklistSaveSettings(60, 10), () -> nanos);
        IntStream.range(0, 2_000).parallel().forEach(i -> taken.addAndGet(takes(A, 1)));

        assertEquals(60, taken.get());
    }

    @Test
    void settings_belowOne_areRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ChecklistSaveSettings(0, 1));
        assertThrows(IllegalArgumentException.class, () -> new ChecklistSaveSettings(1, 0));
        assertDoesNotThrow(() -> new ChecklistSaveSettings(1, 1));
    }

    /** More than half of the connections of an instance would be no limit (SV-488); a minute may have any number. */
    @Test
    void settings_moreThanTenInProgress_areRefused() {
        assertEquals("app.survey.checklist.saves-in-progress is 1 to 10.", assertThrows(IllegalArgumentException.class,
                () -> new ChecklistSaveSettings(60, 11)).getMessage());
        assertDoesNotThrow(() -> new ChecklistSaveSettings(100_000, 10));
    }

    /** SV-488: one line for operations, which tells the two limits apart and does not name the user. */
    @Test
    void take_refused_leavesALineInTheLog(CapturedOutput output) {
        List<ChecklistSaveLimiter.Lease> open = open(A, 4);
        retryAfter(A);
        open.forEach(ChecklistSaveLimiter.Lease::close);
        takes(A, 56);
        retryAfter(A);

        List<String> lines = output.getOut().lines().filter(line -> line.contains("WARN")).toList();
        assertEquals(2, lines.size(), lines.toString());
        assertTrue(lines.get(0).contains("A checklist save was refused: its user has 4 in progress, the most allowed"
                + " (correlationId="), lines.toString());
        assertTrue(lines.get(1).contains("A checklist save was refused: its user has none left of 60 a minute"
                + " (correlationId="), lines.toString());
        assertFalse(output.getAll().contains(A));
    }

    private ChecklistSaveLimiter limiter(int perMinute) {
        return new ChecklistSaveLimiter(new ChecklistSaveSettings(perMinute, 4), () -> nanos);
    }

    private void pass(long millis) {
        nanos += TimeUnit.MILLISECONDS.toNanos(millis);
    }

    private List<ChecklistSaveLimiter.Lease> open(String userId, int saves) {
        return IntStream.range(0, saves).mapToObj(i -> limiter.take(userId)).toList();
    }

    private int takes(String userId, int tries) {
        int taken = 0;
        for (int i = 0; i < tries; i++) {
            try {
                limiter.take(userId).close();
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
