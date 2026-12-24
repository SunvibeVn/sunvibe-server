package vn.sunvibe.auth.core.domain.policy.notice;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

/** acquisition-owner-lead-queue-ui DS-19, DS-24b: when a staff notice may leave, and its share of an hour. */
class StaffNoticePolicyTest {

    /** Vietnam is seven hours ahead of UTC. */
    @ParameterizedTest
    @CsvSource({"2026-12-23T23:59:59Z, false", "2026-12-24T00:00:00Z, true", "2026-12-24T13:59:59Z, true",
            "2026-12-24T14:00:00Z, false"})
    void mayLeaveAt_borders(Instant now, boolean expected) {
        assertEquals(expected, StaffNoticePolicy.mayLeaveAt(now));
    }

    @Test
    void dropBefore_dayAndNight() {
        assertEquals(Instant.parse("2026-12-24T01:00:00Z"), StaffNoticePolicy.dropBefore(Instant.parse("2026-12-24T05:00:00Z")),
                "by day: four hours");
        assertEquals(Instant.parse("2026-12-24T13:55:00Z"), StaffNoticePolicy.dropBefore(Instant.parse("2026-12-24T14:00:00Z")),
                "at night: all but the last five minutes");
        assertEquals(Instant.parse("2026-12-23T23:54:00Z"), StaffNoticePolicy.dropBefore(Instant.parse("2026-12-23T23:59:00Z")),
                "a notice of 07:00 written by a server whose clock runs ahead stays");
    }

    @Test
    void mayTryAt_fourHoursAndTheEvening() {
        Instant noon = Instant.parse("2026-12-24T05:00:00Z");
        assertTrue(StaffNoticePolicy.mayTryAt(noon.plusSeconds(4 * 3600), noon));
        assertFalse(StaffNoticePolicy.mayTryAt(noon.plusSeconds(4 * 3600 + 1), noon));
        assertFalse(StaffNoticePolicy.mayTryAt(Instant.parse("2026-12-24T14:00:00Z"), Instant.parse("2026-12-24T13:30:00Z")));
    }

    @ParameterizedTest
    @CsvSource({"0, 0, 0", "3, 0, 2", "4, 1, 2", "10, 3, 7", "50, 15, 35", "300, 90, 210", "2147483647, 644245094, 1503238552"})
    void shares_ofAFigure(int maxPerHour, int staff, int allBesideStaff) {
        assertEquals(staff, StaffNoticePolicy.staffPerHour(maxPerHour));
        assertEquals(allBesideStaff, StaffNoticePolicy.allBesideStaffPerHour(maxPerHour));
    }
}
