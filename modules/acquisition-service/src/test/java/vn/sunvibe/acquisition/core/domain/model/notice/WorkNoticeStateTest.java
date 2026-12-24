package vn.sunvibe.acquisition.core.domain.model.notice;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** acquisition-owner-lead-queue-ui DS-20, DS-24: how far the History was read, and the limit of the day. */
class WorkNoticeStateTest {

    private static final Instant NOON = Instant.parse("2026-12-24T05:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 24);

    @Test
    void cover_neverGoesBack() {
        WorkNoticeState state = WorkNoticeState.load(NOON, TODAY, 0, 0);

        state.coverUntil(NOON.minusSeconds(1));
        assertEquals(Optional.of(NOON), state.coveredUntil());

        state.coverUntil(NOON.plusSeconds(1));
        assertEquals(Optional.of(NOON.plusSeconds(1)), state.coveredUntil());

        state.stop();
        assertEquals(Optional.empty(), state.coveredUntil());
        state.coverUntil(NOON);
        assertEquals(Optional.of(NOON), state.coveredUntil(), "a new start");
    }

    @Test
    void day_changes_countsStartAgain() {
        WorkNoticeState state = WorkNoticeState.load(NOON, TODAY, 7, 3);

        state.startDay(TODAY);
        assertEquals(7, state.notices());
        assertEquals(3, state.unassignedNotices());

        state.startDay(TODAY.plusDays(1));
        assertEquals(0, state.notices());
        assertEquals(0, state.unassignedNotices());
        assertEquals(TODAY.plusDays(1), state.countedOn());
    }

    @Test
    void mayWrite_unassignedStopsAtHalf() {
        WorkNoticeState state = WorkNoticeState.load(NOON, TODAY, 0, 0);
        for (int i = 0; i < 2; i++) {
            assertTrue(state.mayWrite(WorkNoticeKind.LEAD_UNASSIGNED, 5));
            state.wrote(WorkNoticeKind.LEAD_UNASSIGNED);
        }

        assertFalse(state.mayWrite(WorkNoticeKind.LEAD_UNASSIGNED, 5));
        assertTrue(state.mayWrite(WorkNoticeKind.LEAD_ASSIGNED, 5));
        assertTrue(state.mayWrite(WorkNoticeKind.SURVEY_REVIEW_WAITING, 5));
        assertEquals(2, state.unassignedNotices());
    }

    @Test
    void mayWrite_limitForAll() {
        WorkNoticeState state = WorkNoticeState.load(NOON, TODAY, 4, 0);
        assertFalse(state.isFull(5));
        assertTrue(state.mayWrite(WorkNoticeKind.LEAD_ASSIGNED, 5));

        state.wrote(WorkNoticeKind.LEAD_ASSIGNED);

        assertTrue(state.isFull(5));
        for (WorkNoticeKind kind : WorkNoticeKind.values()) {
            assertFalse(state.mayWrite(kind, 5), kind.name());
        }
    }
}
