package vn.sunvibe.listing.core.domain.model.photo;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the health row says about the photo intake (ADR-013 decision 2; listing-publish E06-S13 spec 3.7, S13-AC-14): it
 * is open only without a pause and with a sweep of the last 10 minutes, and the worker is silent after 10 minutes.
 */
class PhotoIntakeHealthTest {

    private static final Instant NOW = Instant.parse("2026-12-22T08:00:00Z");
    private static final Instant TEN_MINUTES_AGO = NOW.minus(Duration.ofMinutes(10));
    private static final Duration ONE_MICRO = Duration.of(1, ChronoUnit.MICROS);

    @Test
    void accepts_pausedOrStaleOrNeverSwept_false() {
        assertFalse(health(NOW, NOW.minusSeconds(5), PhotoPauseReason.STORE).accepts(NOW), "paused");
        assertFalse(health(TEN_MINUTES_AGO, null, null).accepts(NOW), "the last sweep is 10 minutes old");
        assertFalse(health(null, null, null).accepts(NOW), "no sweep yet");
    }

    @Test
    void accepts_openAndFresh_true() {
        assertTrue(health(NOW, null, null).accepts(NOW));
        assertTrue(health(TEN_MINUTES_AGO.plus(ONE_MICRO), null, null).accepts(NOW));
    }

    @Test
    void workerSilent_oldFreshOrNoSign_eachCase() {
        assertTrue(beat(null).workerSilent(NOW), "no sign yet");
        assertTrue(beat(TEN_MINUTES_AGO).workerSilent(NOW), "the last sign is 10 minutes old");
        assertFalse(beat(TEN_MINUTES_AGO.plus(ONE_MICRO)).workerSilent(NOW));
        assertFalse(beat(NOW).workerSilent(NOW));
    }

    @Test
    void create_pauseWithoutReasonOrReasonWithoutPause_refused() {
        assertThrows(IllegalArgumentException.class, () -> health(NOW, NOW, null));
        assertThrows(IllegalArgumentException.class, () -> health(NOW, null, PhotoPauseReason.STORE));
    }

    private static PhotoIntakeHealth health(Instant sweptAtOrNull, Instant pausedSinceOrNull,
                                            PhotoPauseReason reasonOrNull) {
        return new PhotoIntakeHealth(3, null, sweptAtOrNull, null, null, pausedSinceOrNull, reasonOrNull);
    }

    private static PhotoIntakeHealth beat(Instant beatAtOrNull) {
        return new PhotoIntakeHealth(3, null, NOW, null, beatAtOrNull, null, null);
    }
}
