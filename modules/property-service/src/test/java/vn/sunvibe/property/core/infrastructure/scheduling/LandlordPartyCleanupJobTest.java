package vn.sunvibe.property.core.infrastructure.scheduling;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import vn.sunvibe.property.core.application.usecase.intake.LandlordPartyCleanupUseCase;
import vn.sunvibe.property.core.application.usecase.intake.LandlordPartyCleanupUseCase.Result;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The daily trigger of the landlord clean-up and what it writes to the log (property-create paper-owner spec 4.2, 13). */
class LandlordPartyCleanupJobTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(LandlordPartyCleanupJob.class);
    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();

    @BeforeEach
    void listen() {
        lines.start();
        logger.addAppender(lines);
    }

    @AfterEach
    void stopListening() {
        logger.detachAppender(lines);
    }

    private List<String> logged(LandlordPartyCleanupUseCase useCase) {
        lines.list.clear();
        new LandlordPartyCleanupJob(useCase).cleanUp();
        return lines.list.stream().map(line -> line.getLevel() + " " + line.getFormattedMessage()).toList();
    }

    @Test
    void job_callsTheUseCaseOnce() {
        AtomicInteger runs = new AtomicInteger();

        logged(() -> {
            runs.incrementAndGet();
            return new Result(0, 0, 0, 0, 0, 0, false);
        });

        assertEquals(1, runs.get());
    }

    @Test
    void job_logsCountsOnly() {
        String clean = "INFO LANDLORD_CLEANUP voided=1 discarded=2 forgotten=3 typedCleared=4 skipped=5 failed=0 more=false";
        assertEquals(List.of(clean), logged(() -> new Result(1, 2, 3, 4, 5, 0, false)));

        for (Result unfinished : List.of(new Result(0, 0, 0, 0, 0, 6, false), new Result(0, 0, 0, 0, 0, 0, true),
                new Result(0, 0, 0, 0, 0, 6, true))) {
            String numbers = "failed=" + unfinished.failed() + " more=" + unfinished.more();
            assertEquals(List.of("INFO LANDLORD_CLEANUP voided=0 discarded=0 forgotten=0 typedCleared=0 skipped=0 " + numbers,
                    "WARN LANDLORD_CLEANUP_UNFINISHED " + numbers), logged(() -> unfinished));
        }
    }

    /** The next day's run is due all the same, and a message of the database could quote a row. */
    @Test
    void job_failure_isLoggedAndSwallowed() {
        assertEquals(List.of("ERROR LANDLORD_CLEANUP_STOPPED error=IllegalStateException"), logged(() -> {
            throw new IllegalStateException("+84900000001");
        }));
        assertEquals(Level.ERROR, lines.list.getFirst().getLevel());
        assertNull(lines.list.getFirst().getThrowableProxy());
    }

    @Test
    void cron_everyNightInVietnam() throws Exception {
        Scheduled schedule = LandlordPartyCleanupJob.class.getMethod("cleanUp").getAnnotation(Scheduled.class);
        String cron = schedule.cron().replaceFirst("^\\$\\{app\\.property\\.intake\\.landlord-cleanup\\.cron:(.*)}$", "$1");
        ZoneId vietnam = ZoneId.of(schedule.zone());

        assertEquals("Asia/Ho_Chi_Minh", schedule.zone());
        assertEquals(ZonedDateTime.parse("2026-12-30T21:15:00Z").toInstant(), CronExpression.parse(cron)
                .next(ZonedDateTime.parse("2026-12-30T01:00:00Z").withZoneSameInstant(vietnam)).toInstant());
    }
}
