package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

/** The wait of {@link VietnamDay}: none during the day, past midnight in Vietnam (17:00 UTC) in its last minute. */
class VietnamDayTest {

	@Test
	void untilRoom_duringTheDay_noWait() {
		assertEquals(Duration.ZERO, VietnamDay.untilRoom(Instant.parse("2026-12-25T05:00:00Z")));
		assertEquals(Duration.ZERO, VietnamDay.untilRoom(Instant.parse("2026-12-25T16:59:00Z")));
		assertEquals(Duration.ZERO, VietnamDay.untilRoom(Instant.parse("2026-12-25T17:00:00Z")));
	}

	@Test
	void untilRoom_lastMinuteOfTheDay_waitsPastMidnight() {
		assertEquals(Duration.ofMillis(60_999), VietnamDay.untilRoom(Instant.parse("2026-12-25T16:59:00.001Z")));
		assertEquals(Duration.ofMillis(1_200), VietnamDay.untilRoom(Instant.parse("2026-12-25T16:59:59.800Z")));
	}
}
