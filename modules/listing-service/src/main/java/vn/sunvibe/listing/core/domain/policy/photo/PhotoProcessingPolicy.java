package vn.sunvibe.listing.core.domain.policy.photo;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The timing and the limits of a listing photo's processing (listing-publish E06-S12 spec 3.3, 3.4, 3.8, 5.2). Each number
 * of that table that a rule uses is written here, and nowhere else.
 */
public final class PhotoProcessingPolicy {

    /** How long a claim holds a job; each step of a run renews it. */
    public static final Duration LEASE = Duration.ofMinutes(5);
    /** Attempts of one job, the first one included. */
    public static final int MAX_ATTEMPTS = 6;
    /** A photo that waits this long after its receipt is shown as delayed. */
    public static final Duration DELAYED_AFTER = Duration.ofMinutes(3);
    /** ADR-011, ADR-013 decision 3: no source stays an hour, so none this old is used any more. */
    public static final Duration MAX_SOURCE_AGE = Duration.ofMinutes(50);
    /** A quarantine object this old that no waiting photo and no running upload names is deleted. */
    public static final Duration ORPHAN_SOURCE_AGE = Duration.ofMinutes(55);
    /** A media object this old that no photo records is deleted. */
    public static final Duration ORPHAN_VARIANT_AGE = Duration.ofMinutes(60);
    /** ADR-011 decision 5: a quarantine object this old that could not be deleted pauses the intake. */
    public static final Duration SOURCE_OVERDUE_AGE = Duration.ofMinutes(60);
    /** ADR-011 decision 5: so does a media object this old that no photo records. */
    public static final Duration VARIANT_OVERDUE_AGE = Duration.ofHours(24);

    private static final List<Duration> BACKOFF = List.of(Duration.ofSeconds(30), Duration.ofMinutes(1),
            Duration.ofMinutes(2), Duration.ofMinutes(5), Duration.ofMinutes(10));
    private static final int SCAN_CONDITIONS_TO_REJECT = 3;
    private static final int PROCESSOR_LIMITS_TO_REJECT = 2;
    /** SV-396, as survey has it (SV-213): fewer copies than these say nothing about the database. */
    private static final int COPIES_TO_JUDGE = 20;

    private PhotoProcessingPolicy() {
    }

    public static Instant leaseEnd(Instant now) {
        return now.plus(LEASE);
    }

    /** Whether the attempt a claim has just counted is one too many: the last one ended without a word. */
    public static boolean attemptsUsedUp(int attempts) {
        return attempts > MAX_ATTEMPTS;
    }

    /** When attempt {@code attempts}, counted from 1, is tried again; empty after the last one. */
    public static Optional<Instant> retryAt(int attempts, Instant now) {
        return attempts < MAX_ATTEMPTS ? Optional.of(now.plus(BACKOFF.get(attempts - 1))) : Optional.empty();
    }

    /** Whether a source received then may no longer be used. */
    public static boolean sourceTooOld(Instant receivedAt, Instant now) {
        return !now.isBefore(receivedAt.plus(MAX_SOURCE_AGE));
    }

    /** Whether one more scan condition rejects the photo, after so many limits of its earlier runs. */
    public static boolean scanConditionFinal(int earlierHits) {
        return earlierHits + 1 >= SCAN_CONDITIONS_TO_REJECT;
    }

    /** Whether one more limit of the processor rejects the photo, after so many limits of its earlier runs. */
    public static boolean processorLimitFinal(int earlierHits) {
        return earlierHits + 1 >= PROCESSOR_LIMITS_TO_REJECT;
    }

    /** Whether so few stored copies are no evidence about the database. */
    public static boolean tooFewToJudge(int copies) {
        return copies < COPIES_TO_JUDGE;
    }

    /** Whether so many copies have no row that the database is in doubt and none may be deleted: more than half. */
    public static boolean tooManyUnnamed(int unnamed, int copies) {
        return !tooFewToJudge(copies) && unnamed * 2L > copies;
    }
}
