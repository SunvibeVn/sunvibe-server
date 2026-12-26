package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.ServiceLoader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.Extension;

/** The wait of {@link VietnamDayExtension}: none during the day, past midnight in Vietnam (17:00 UTC) in its last minute. */
class VietnamDayExtensionTest {

	/** Autodetection reads this list (junit-platform.properties): without the entry no test waits. */
	@Test
	void extension_isInTheListJUnitReads() {
		assertTrue(ServiceLoader.load(Extension.class).stream()
				.anyMatch(entry -> entry.type() == VietnamDayExtension.class));
	}

	@Test
	void untilRoom_duringTheDay_noWait() {
		assertEquals(Duration.ZERO, VietnamDayExtension.untilRoom(Instant.parse("2026-12-25T05:00:00Z")));
		assertEquals(Duration.ZERO, VietnamDayExtension.untilRoom(Instant.parse("2026-12-25T16:59:00Z")));
		assertEquals(Duration.ZERO, VietnamDayExtension.untilRoom(Instant.parse("2026-12-25T17:00:00Z")));
	}

	@Test
	void untilRoom_lastMinuteOfTheDay_waitsPastMidnight() {
		assertEquals(Duration.ofMillis(60_999), VietnamDayExtension.untilRoom(Instant.parse("2026-12-25T16:59:00.001Z")));
		assertEquals(Duration.ofMillis(1_200), VietnamDayExtension.untilRoom(Instant.parse("2026-12-25T16:59:59.800Z")));
	}
}
