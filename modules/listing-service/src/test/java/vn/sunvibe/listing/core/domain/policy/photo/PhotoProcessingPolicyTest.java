package vn.sunvibe.listing.core.domain.policy.photo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The timing and the limits of a photo's processing (listing-publish E06-S12 spec 3.3, 3.8, 5.2). */
class PhotoProcessingPolicyTest {

    private static final Instant NOW = Instant.parse("2026-12-21T03:00:00Z");
    private static final Duration TICK = Duration.ofNanos(1_000);

    @ParameterizedTest
    @CsvSource({"1, PT30S", "2, PT1M", "3, PT2M", "4, PT5M", "5, PT10M", "6, "})
    void retryAt_eachAttempt_itsBackoffThenNone(int attempts, Duration backoffOrNull) {
        assertEquals(Optional.ofNullable(backoffOrNull).map(NOW::plus), PhotoProcessingPolicy.retryAt(attempts, NOW));
    }

    /** The claim counts the attempt, so the sixth still runs and a seventh claim finds none left. */
    @Test
    void attemptsUsedUp_sixthAndSeventh_onlySeventh() {
        assertFalse(PhotoProcessingPolicy.attemptsUsedUp(1));
        assertFalse(PhotoProcessingPolicy.attemptsUsedUp(6));
        assertTrue(PhotoProcessingPolicy.attemptsUsedUp(7));
    }

    @Test
    void leaseEnd_now_fiveMinutesLater() {
        assertEquals(NOW.plus(Duration.ofMinutes(5)), PhotoProcessingPolicy.leaseEnd(NOW));
    }

    @Test
    void sourceTooOld_bound_fromFiftyMinutes() {
        Instant fiftyMinutesLater = NOW.plus(Duration.ofMinutes(50));

        assertFalse(PhotoProcessingPolicy.sourceTooOld(NOW, fiftyMinutesLater.minus(TICK)));
        assertTrue(PhotoProcessingPolicy.sourceTooOld(NOW, fiftyMinutesLater));
    }

    /** The third scan condition rejects a photo, and the second processor limit. */
    @Test
    void limits_earlierHits_thirdConditionSecondLimit() {
        assertFalse(PhotoProcessingPolicy.scanConditionFinal(0));
        assertFalse(PhotoProcessingPolicy.scanConditionFinal(1));
        assertTrue(PhotoProcessingPolicy.scanConditionFinal(2));
        assertFalse(PhotoProcessingPolicy.processorLimitFinal(0));
        assertTrue(PhotoProcessingPolicy.processorLimitFinal(1));
    }

    /** SV-396: a share is judged from 20 copies on, and only more than half puts the database in doubt. */
    @Test
    void tooManyUnnamed_sampleAndHalf_onlyAboveBoth() {
        assertTrue(PhotoProcessingPolicy.tooFewToJudge(19));
        assertFalse(PhotoProcessingPolicy.tooFewToJudge(20));
        assertFalse(PhotoProcessingPolicy.tooManyUnnamed(19, 19));
        assertFalse(PhotoProcessingPolicy.tooManyUnnamed(10, 20));
        assertTrue(PhotoProcessingPolicy.tooManyUnnamed(11, 20));
    }

    /** No source stays an hour: the sweep comes every 5 minutes, and a source without a waiting photo goes from 55 on. */
    @Test
    void sweepAges_values_fiftyFiveAndSixty() {
        assertEquals(Duration.ofMinutes(55), PhotoProcessingPolicy.ORPHAN_SOURCE_AGE);
        assertEquals(Duration.ofMinutes(60), PhotoProcessingPolicy.ORPHAN_VARIANT_AGE);
    }
}
