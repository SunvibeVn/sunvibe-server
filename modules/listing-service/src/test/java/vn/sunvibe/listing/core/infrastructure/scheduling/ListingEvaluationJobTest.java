package vn.sunvibe.listing.core.infrastructure.scheduling;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import vn.sunvibe.listing.core.application.usecase.ListingEvaluationUseCase;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The listing job's trigger (listing-publish E06-S7c spec E06S7c-D2, A-5): a fixed rate with the same initial delay from
 * {@code app.listing.evaluation.interval}, an interval from 10 to 30 seconds or no start-up, and one run of the use case
 * per trigger while {@code app.listing.evaluation.enabled} is on, none while it is off.
 */
class ListingEvaluationJobTest {

    private static final String INTERVAL = "${app.listing.evaluation.interval:30s}";

    @Test
    void evaluate_enabledOrDisabled_runsOnlyWhenEnabled() {
        AtomicInteger enabledRuns = new AtomicInteger();
        AtomicInteger disabledRuns = new AtomicInteger();
        ListingEvaluationJob enabled = new ListingEvaluationJob(counting(enabledRuns), true, Duration.ofSeconds(20));
        ListingEvaluationJob disabled = new ListingEvaluationJob(counting(disabledRuns), false, Duration.ofSeconds(20));

        enabled.evaluate();
        enabled.evaluate();
        disabled.evaluate();
        disabled.evaluate();

        assertAll(
                () -> assertEquals(2, enabledRuns.get(), "enabled: one run per trigger"),
                () -> assertEquals(0, disabledRuns.get(), "never when disabled"));
    }

    @Test
    void new_intervalOutsideTenToThirtySeconds_refused() {
        AtomicInteger runs = new AtomicInteger();

        assertAll(
                () -> assertThrows(IllegalStateException.class,
                        () -> new ListingEvaluationJob(counting(runs), true, Duration.ofSeconds(9))),
                () -> assertThrows(IllegalStateException.class,
                        () -> new ListingEvaluationJob(counting(runs), true, Duration.ofSeconds(31))),
                () -> assertDoesNotThrow(() -> new ListingEvaluationJob(counting(runs), true, Duration.ofSeconds(10)),
                        "10 s accepted"),
                () -> assertDoesNotThrow(() -> new ListingEvaluationJob(counting(runs), true, Duration.ofSeconds(30)),
                        "30 s accepted"));
    }

    @Test
    void evaluate_annotation_fixedRateWithSameInitialDelay() throws NoSuchMethodException {
        Scheduled scheduled = ListingEvaluationJob.class.getMethod("evaluate").getAnnotation(Scheduled.class);

        assertAll(
                () -> assertNotNull(scheduled, "the @Scheduled annotation"),
                () -> assertEquals(INTERVAL, scheduled == null ? null : scheduled.fixedRateString(), "fixedRateString"),
                () -> assertEquals(INTERVAL, scheduled == null ? null : scheduled.initialDelayString(),
                        "initialDelayString"),
                () -> assertEquals("", scheduled == null ? null : scheduled.fixedDelayString(), "fixedDelayString"),
                () -> assertEquals("", scheduled == null ? null : scheduled.cron(), "cron"));
    }

    private static ListingEvaluationUseCase counting(AtomicInteger runs) {
        return runs::incrementAndGet;
    }
}
