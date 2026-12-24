package vn.sunvibe.acquisition.core.infrastructure.scheduling;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** acquisition-owner-lead-queue-ui DS-19, DS-22: the hours of the runs, for a machine in any zone. */
class WorkNoticeJobTest {

    private static ZonedDateTime nextRun(String utc) throws NoSuchMethodException {
        Scheduled schedule = WorkNoticeJob.class.getMethod("announceNewWork").getAnnotation(Scheduled.class);
        String cron = schedule.cron().replaceAll("^\\$\\{app\\.acquisition\\.work-notice\\.cron:(.*)}$", "$1");
        ZonedDateTime from = ZonedDateTime.parse(utc).withZoneSameInstant(ZoneId.of(schedule.zone()));
        return CronExpression.parse(cron).next(from).withZoneSameInstant(ZoneId.of("UTC"));
    }

    @Test
    void cron_firstAtSevenLastAtQuarterToNine() throws Exception {
        ZoneId utc = ZoneId.of("UTC");
        assertEquals(ZonedDateTime.of(2026, 12, 24, 0, 0, 0, 0, utc), nextRun("2026-12-23T13:46:00Z"),
                "after 20:46 the next one is at 07:00");
        assertEquals(ZonedDateTime.of(2026, 12, 24, 0, 15, 0, 0, utc), nextRun("2026-12-24T00:00:00Z"));
        assertEquals(ZonedDateTime.of(2026, 12, 24, 13, 45, 0, 0, utc), nextRun("2026-12-24T13:30:00Z"),
                "the last one is at 20:45");
        assertEquals(ZonedDateTime.of(2026, 12, 25, 0, 0, 0, 0, utc), nextRun("2026-12-24T13:45:00Z"));
    }

    /** The job has no switch of its own: the run has to learn that the notices are off. */
    @Test
    void job_switchOff_stillRuns() {
        AtomicInteger runs = new AtomicInteger();

        new WorkNoticeJob(runs::incrementAndGet).announceNewWork();

        assertEquals(1, runs.get());
    }
}
