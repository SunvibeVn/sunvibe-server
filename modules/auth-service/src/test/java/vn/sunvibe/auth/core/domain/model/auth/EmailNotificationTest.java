package vn.sunvibe.auth.core.domain.model.auth;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** acquisition-owner-lead-queue-ui DS-26: the tries of a staff notice end after four hours, or at 21:00 in Vietnam. */
class EmailNotificationTest {

    private static final StaffNoticeDetail DETAIL = StaffNoticeDetail.of(List.of("SV-7K3M-Q9TX", "SV-7K3M-Q9TY"));

    private static EmailNotification notice(Instant now) {
        return EmailNotification.staffNotice(1L, "user-1", "LEAD_ASSIGNED", "sale@example.com", DETAIL, now);
    }

    @Test
    void staff_mailServerDown_givenUpInsideFourHours() {
        Instant written = Instant.parse("2026-12-24T01:00:00Z");
        EmailNotification notice = notice(written);
        assertEquals(written, notice.getNextAttemptAt(), "due at once");

        for (Duration wait : List.of(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30), Duration.ofHours(2))) {
            Instant triedAt = notice.getNextAttemptAt();
            assertTrue(notice.registerFailure(triedAt));
            assertEquals(triedAt.plus(wait), notice.getNextAttemptAt());
            assertEquals(DETAIL.text(), notice.getDetail());
        }

        assertFalse(notice.registerFailure(notice.getNextAttemptAt()), "the next try would come after the four hours");
        assertEquals(4, notice.getAttempts());
    }

    @Test
    void staff_nextTryAfterNine_isGivenUp() {
        assertTrue(notice(Instant.parse("2026-12-24T13:50:00Z")).registerFailure(Instant.parse("2026-12-24T13:58:59Z")));
        assertFalse(notice(Instant.parse("2026-12-24T13:50:00Z")).registerFailure(Instant.parse("2026-12-24T13:59:00Z")));
    }

    /** Every other notice keeps its five tries, at any hour. */
    @Test
    void otherNotice_nextTryAfterNine_waits() {
        Instant evening = Instant.parse("2026-12-24T13:59:30Z");
        EmailNotification notice = EmailNotification.ownerNotice(2L, "user-2", "OWNER_WITHDRAWN", "owner@example.com", evening);

        for (int failure = 1; failure <= 5; failure++) {
            assertTrue(notice.registerFailure(evening));
        }
        assertFalse(notice.registerFailure(evening));
        assertNull(notice.getDetail());
    }
}
