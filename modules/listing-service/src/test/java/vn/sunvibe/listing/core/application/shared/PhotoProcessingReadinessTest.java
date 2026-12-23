package vn.sunvibe.listing.core.application.shared;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import vn.sunvibe.listing.core.testsupport.InMemoryMediaStore;
import vn.sunvibe.listing.core.testsupport.ScriptedNormalizer;
import vn.sunvibe.listing.core.testsupport.ScriptedScanner;
import vn.sunvibe.media.common.ProbeResult;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The gate before a photo job is claimed (listing-publish E06-S12 spec 5.6): a job is taken only when the scanner and the
 * processor both answered a probe lately, so an outage spends no attempt of a photo.
 */
class PhotoProcessingReadinessTest {

    private static final Instant NOW = Instant.parse("2026-12-21T08:00:00Z");
    private static final List<String> BOTH = List.of("scanner.probe", "processor.probe");

    private final List<String> calls = new ArrayList<>();
    private final ScriptedScanner scanner = new ScriptedScanner(calls);
    private final ScriptedNormalizer normalizer = new ScriptedNormalizer(calls);
    private final PhotoProcessingReadiness readiness = new PhotoProcessingReadiness(
            new ListingPhotoClients(new InMemoryMediaStore(calls), scanner, normalizer));
    private final Logger logger = (Logger) LoggerFactory.getLogger(PhotoProcessingReadiness.class);
    private final ListAppender<ILoggingEvent> log = new ListAppender<>();

    @BeforeEach
    void captureLog() {
        log.start();
        logger.addAppender(log);
    }

    @AfterEach
    void releaseLog() {
        logger.detachAppender(log);
    }

    @Test
    void open_bothProbesPass_openForFiveMinutes() {
        assertTrue(readiness.open(NOW));
        assertEquals(BOTH, calls);

        assertTrue(readiness.open(NOW.plus(Duration.ofMinutes(5)).minusMillis(1)));
        assertEquals(BOTH, calls, "a pass is not asked for again while it is fresh");

        scanner.probe = () -> ProbeResult.INCOMPLETE;
        assertFalse(readiness.open(NOW.plus(Duration.ofMinutes(5))));
    }

    @Test
    void open_eitherProbeFails_closedFifteenSeconds() {
        Supplier<ProbeResult> throwing = () -> {
            throw new IllegalStateException("the probe broke");
        };
        Instant now = NOW;
        for (Supplier<ProbeResult> failure : List.<Supplier<ProbeResult>>of(() -> ProbeResult.WRONG_ANSWER,
                () -> ProbeResult.INCOMPLETE, throwing)) {
            for (boolean ofScanner : List.of(true, false)) {
                scanner.probe = ofScanner ? failure : () -> ProbeResult.PASSED;
                normalizer.probe = ofScanner ? () -> ProbeResult.PASSED : failure;
                assertFalse(readiness.open(now));

                scanner.probe = () -> ProbeResult.PASSED;
                normalizer.probe = () -> ProbeResult.PASSED;
                calls.clear();
                assertFalse(readiness.open(now.plusSeconds(15).minusMillis(1)));
                assertEquals(List.of(), calls, "nothing is probed while the gate waits");

                assertTrue(readiness.open(now.plusSeconds(15)));
                now = now.plus(Duration.ofMinutes(10));
            }
        }
    }

    @Test
    void dropPass_nextOpen_probesAgain() {
        assertTrue(readiness.open(NOW));
        calls.clear();

        readiness.dropPass();
        assertTrue(readiness.open(NOW.plusSeconds(1)));

        assertEquals(BOTH, calls);
    }

    @Test
    void closed_warnOnceErrorAtFiveMinutesInfoOnOpening() {
        normalizer.probe = () -> ProbeResult.INCOMPLETE;
        for (int seconds = 0; seconds < 300; seconds += 15) {
            assertFalse(readiness.open(NOW.plusSeconds(seconds)));
        }
        assertEquals(List.of(Level.WARN), levels());

        for (int seconds = 300; seconds < 600; seconds += 15) {
            assertFalse(readiness.open(NOW.plusSeconds(seconds)));
        }
        assertEquals(List.of(Level.WARN, Level.ERROR), levels());

        normalizer.probe = () -> ProbeResult.PASSED;
        assertTrue(readiness.open(NOW.plusSeconds(600)));
        assertTrue(readiness.open(NOW.plusSeconds(605)));
        assertEquals(List.of(Level.WARN, Level.ERROR, Level.INFO), levels());

        // the next closing is reported from its own start
        normalizer.probe = () -> ProbeResult.WRONG_ANSWER;
        assertFalse(readiness.open(NOW.plusSeconds(900)));
        assertEquals(List.of(Level.WARN, Level.ERROR, Level.INFO, Level.WARN), levels());
    }

    /** Processing is off: the holder has the store only. */
    @Test
    void open_noClients_falseWithoutProbe() {
        PhotoProcessingReadiness off = new PhotoProcessingReadiness(
                new ListingPhotoClients(new InMemoryMediaStore(calls), null, null));

        assertFalse(off.open(NOW));

        assertEquals(List.of(), calls);
        assertEquals(List.of(), levels());
    }

    private List<Level> levels() {
        return log.list.stream().map(ILoggingEvent::getLevel).toList();
    }
}
