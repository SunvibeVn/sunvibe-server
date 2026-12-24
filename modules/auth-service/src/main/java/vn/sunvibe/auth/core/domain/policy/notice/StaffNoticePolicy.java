package vn.sunvibe.auth.core.domain.policy.notice;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;

/**
 * When a notice of new work may leave and how much of an hour's mail such notices may take
 * (acquisition-owner-lead-queue-ui DS-D11, DS-D15).
 */
public final class StaffNoticePolicy {

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final LocalTime FIRST = LocalTime.of(7, 0);
    private static final LocalTime END = LocalTime.of(21, 0);
    /** Older than this, the lead list tells more than the mail. */
    private static final Duration LONGEST_WAIT = Duration.ofHours(4);
    /** In the evening nothing waits for the morning; a server whose clock runs ahead keeps what it just wrote. */
    private static final Duration LONGEST_WAIT_AT_NIGHT = Duration.ofMinutes(5);
    private static final long STAFF_PERCENT = 30;
    private static final long ALL_BESIDE_STAFF_PERCENT = 70;

    private StaffNoticePolicy() {
    }

    /** From 07:00 to before 21:00 in Vietnam. */
    public static boolean mayLeaveAt(Instant now) {
        LocalTime time = now.atZone(VIETNAM).toLocalTime();
        return !time.isBefore(FIRST) && time.isBefore(END);
    }

    /** A notice written before this is dropped unsent. */
    public static Instant dropBefore(Instant now) {
        return now.minus(mayLeaveAt(now) ? LONGEST_WAIT : LONGEST_WAIT_AT_NIGHT);
    }

    /** Whether a try at {@code next} can still send a notice written at {@code createdAt}. */
    public static boolean mayTryAt(Instant next, Instant createdAt) {
        return !next.isAfter(createdAt.plus(LONGEST_WAIT)) && mayLeaveAt(next);
    }

    /** The staff notices that may leave in an hour, rounded down. */
    public static int staffPerHour(int maxPerHour) {
        return (int) (maxPerHour * STAFF_PERCENT / 100);
    }

    /** All mail of an hour, the staff notice itself included, up to which one may still leave; rounded down. */
    public static int allBesideStaffPerHour(int maxPerHour) {
        return (int) (maxPerHour * ALL_BESIDE_STAFF_PERCENT / 100);
    }
}
