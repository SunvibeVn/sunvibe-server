package vn.sunvibe;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * The calendar day of a fixture that tells the server "today" and then sends a command that accepts that date only while
 * it still is today: a run that crosses midnight in Vietnam (17:00 UTC) between the two is refused rightly, and the test
 * is red without a defect. Such a fixture takes its day here, which waits past midnight when less than {@link #ROOM} of
 * the day is left. A run waits at most that long, once.
 */
public final class VietnamDay {

	private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

	/** Longer than any fixture takes between the date and its command, a command held behind a lock included. */
	private static final Duration ROOM = Duration.ofMinutes(1);

	private VietnamDay() {
	}

	/** Today in Vietnam, with at least {@link #ROOM} of the day left. */
	public static LocalDate withRoomLeft() throws InterruptedException {
		Instant now = Instant.now();
		for (Duration wait = untilRoomLeft(now); !wait.isZero(); wait = untilRoomLeft(now)) {
			Thread.sleep(wait);
			now = Instant.now();
		}
		return LocalDate.ofInstant(now, ZONE);
	}

	/** How long to wait at {@code now}: until the next midnight in Vietnam in the last {@link #ROOM} of a day, else zero. */
	static Duration untilRoomLeft(Instant now) {
		Instant midnight = LocalDate.ofInstant(now, ZONE).plusDays(1).atStartOfDay(ZONE).toInstant();
		Duration left = Duration.between(now, midnight);
		return left.compareTo(ROOM) < 0 ? left : Duration.ZERO;
	}
}
