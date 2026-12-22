package vn.sunvibe.listing.core.domain.model.photo;

import java.time.Duration;
import java.time.Instant;

/**
 * The one row that says whether listing takes photos now, shared by every instance (ADR-013 decision 2; listing-publish
 * E06-S13 spec 3.7, 5.5). {@code failureSeq} counts the failures, so a clean sweep that began before a newer one cannot
 * lift the pause. A pause has its start and its reason, or there is none.
 */
public record PhotoIntakeHealth(long failureSeq, Instant lastFailureAtOrNull, Instant lastSweepOkAtOrNull,
                                Instant lastProbeOkAtOrNull, Instant lastWorkerBeatAtOrNull,
                                Instant intakePausedSinceOrNull, PhotoPauseReason pauseReasonOrNull) {

    /** ADR-011 decision 5: how long the last complete sweep, and the last sign of the worker, count. */
    public static final Duration SIGN_VALID = Duration.ofMinutes(10);

    public PhotoIntakeHealth {
        if ((intakePausedSinceOrNull == null) != (pauseReasonOrNull == null)) {
            throw new IllegalArgumentException("a pause has its start and its reason together");
        }
    }

    /** Whether a new photo or its bytes are taken: not paused, and a sweep finished less than 10 minutes ago. */
    public boolean accepts(Instant now) {
        return intakePausedSinceOrNull == null && isFresh(lastSweepOkAtOrNull, now);
    }

    /** Whether nothing worked on a photo for 10 minutes, or has never yet. */
    public boolean workerSilent(Instant now) {
        return !isFresh(lastWorkerBeatAtOrNull, now);
    }

    private static boolean isFresh(Instant signOrNull, Instant now) {
        return signOrNull != null && now.isBefore(signOrNull.plus(SIGN_VALID));
    }
}
