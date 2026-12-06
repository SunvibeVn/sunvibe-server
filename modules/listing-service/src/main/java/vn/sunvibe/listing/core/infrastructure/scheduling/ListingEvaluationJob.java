package vn.sunvibe.listing.core.infrastructure.scheduling;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.usecase.ListingEvaluationUseCase;

import java.time.Duration;

/**
 * The listing job's trigger (listing-publish E06-S7c spec E06S7c-D2; ADR-012 decision 6, D12-6): a fixed rate of
 * {@code app.listing.evaluation.interval} (30 seconds by default, with the same initial delay) on Boot's one default
 * scheduler thread, which the modules' jobs share and which never overlaps two runs of this instance. Fixed rate, so the
 * start of one run to the start of the next is the interval whatever the run's time: a change reaches its signal within
 * one interval plus a run's time. Every instance triggers; the run claims its lease in the database (no ShedLock). With
 * {@code app.listing.evaluation.enabled} off (the test profile) a trigger returns at once. An interval outside 10 to 30
 * seconds stops the start-up (spec A-5).
 */
@Component
public class ListingEvaluationJob {

    private static final Duration SHORTEST = Duration.ofSeconds(10);
    private static final Duration LONGEST = Duration.ofSeconds(30);

    private final ListingEvaluationUseCase evaluation;
    private final boolean enabled;

    public ListingEvaluationJob(ListingEvaluationUseCase evaluation,
                                @Value("${app.listing.evaluation.enabled:true}") boolean enabled,
                                @Value("${app.listing.evaluation.interval:30s}") Duration interval) {
        if (interval.compareTo(SHORTEST) < 0 || interval.compareTo(LONGEST) > 0) {
            throw new IllegalStateException("app.listing.evaluation.interval must be 10 to 30 seconds");
        }
        this.evaluation = evaluation;
        this.enabled = enabled;
    }

    @Scheduled(fixedRateString = "${app.listing.evaluation.interval:30s}",
            initialDelayString = "${app.listing.evaluation.interval:30s}")
    public void evaluate() {
        if (enabled) {
            evaluation.runOnce();
        }
    }
}
