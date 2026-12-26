package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

/** The wait of {@link VietnamDay}: none during the day, past midnight in Vietnam (17:00 UTC) in its last minute. */
class VietnamDayTest {

	@Test
	void untilRoomLeft_duringTheDay_noWait() {
		assertEquals(Duration.ZERO, VietnamDay.untilRoomLeft(Instant.parse("2026-12-25T05:00:00Z")));
		assertEquals(Duration.ZERO, VietnamDay.untilRoomLeft(Instant.parse("2026-12-25T16:59:00Z")));
		assertEquals(Duration.ZERO, VietnamDay.untilRoomLeft(Instant.parse("2026-12-25T17:00:00Z")));
	}

	@Test
	void untilRoomLeft_lastMinuteOfTheDay_waitsUntilMidnight() {
		assertEquals(Duration.ofMillis(59_999), VietnamDay.untilRoomLeft(Instant.parse("2026-12-25T16:59:00.001Z")));
		assertEquals(Duration.ofMillis(200), VietnamDay.untilRoomLeft(Instant.parse("2026-12-25T16:59:59.800Z")));
	}
}
