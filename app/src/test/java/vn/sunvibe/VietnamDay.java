package vn.sunvibe;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Keeps a test within one calendar day of Vietnam. A test that tells the server "today" and then sends a command that
 * accepts that date only while it still is today, or that compares a stored date with today, is red without a defect when
 * midnight (17:00 UTC) falls in between. Called at the start of each test, before it takes any date.
 */
public final class VietnamDay {

	private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

	/** Longer than any test that uses this; the longest took 12 seconds in CI on 2026-12-25. */
	private static final Duration ROOM = Duration.ofMinutes(1);

	/** Past midnight by this much, so that a clock set back a little does not return to the old day. */
	private static final Duration PAST_MIDNIGHT = Duration.ofSeconds(1);

	private VietnamDay() {
	}

	/** Waits past midnight in Vietnam when less than {@link #ROOM} of the day is left. */
	public static void waitForRoom() throws InterruptedException {
		Thread.sleep(untilRoom(Instant.now()));
	}

	/** How long to wait at {@code now}: past the next midnight in the last {@link #ROOM} of a day, else zero. */
	static Duration untilRoom(Instant now) {
		Instant midnight = LocalDate.ofInstant(now, ZONE).plusDays(1).atStartOfDay(ZONE).toInstant();
		Duration left = Duration.between(now, midnight);
		return left.compareTo(ROOM) < 0 ? left.plus(PAST_MIDNIGHT) : Duration.ZERO;
	}
}
