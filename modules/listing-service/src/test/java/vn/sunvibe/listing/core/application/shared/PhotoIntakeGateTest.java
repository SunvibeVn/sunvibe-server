package vn.sunvibe.listing.core.application.shared;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.domain.model.photo.PhotoIntakeHealth;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;
import vn.sunvibe.listing.core.testsupport.InMemoryPhotoIntakeHealthRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Whether listing takes photos now, asked of the health row (listing-publish E06-S13 spec 3.7, 5.5, S13-AC-13). */
class PhotoIntakeGateTest {

    private static final Instant NOW = Instant.parse("2026-12-22T08:00:00Z");

    private final InMemoryPhotoIntakeHealthRepository health = new InMemoryPhotoIntakeHealthRepository();
    private final PhotoIntakeGate gate = new PhotoIntakeGate(health);

    @Test
    void open_eachRow_itsAnswerNothingWritten() {
        health.put(new PhotoIntakeHealth(0, null, NOW.minusSeconds(300), null, null, null, null));
        assertTrue(gate.open(NOW));
        assertFalse(gate.open(NOW.plus(Duration.ofMinutes(5))), "the last sweep is too old");

        health.paused(PhotoPauseReason.NOT_STARTED, NOW);
        assertFalse(gate.open(NOW), "paused");

        assertEquals(List.of("health.read", "health.read", "health.read"), health.calls());
    }
}
