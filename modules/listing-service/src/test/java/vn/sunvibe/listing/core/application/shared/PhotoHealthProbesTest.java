package vn.sunvibe.listing.core.application.shared;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.listing.core.application.shared.PhotoHealthProbes.ProbeRun;
import vn.sunvibe.listing.core.application.shared.PhotoHealthProbes.SweepOutcome;
import vn.sunvibe.listing.core.domain.model.photo.PhotoIntakeHealth;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoJobRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoJobRepository.Job;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoReadCountRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryMediaStore;
import vn.sunvibe.listing.core.testsupport.InMemoryPhotoIntakeHealthRepository;
import vn.sunvibe.listing.core.testsupport.NoDatabaseTransactions;
import vn.sunvibe.listing.core.testsupport.ScriptedNormalizer;
import vn.sunvibe.listing.core.testsupport.ScriptedScanner;
import vn.sunvibe.media.common.ProbeResult;
import vn.sunvibe.media.store.StoreUnavailableException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason.DELETION_OVERDUE;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason.NOT_STARTED;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason.PROCESSING_OFF;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason.PROCESSOR;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason.SCANNER;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason.STORE;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason.WORKER_STALE;

/**
 * The probes behind the health of the photo intake and the only writer of its row (ADR-013 decision 2; listing-publish
 * E06-S13 spec 3.7, 5.5, S13-AC-14; plan E06S13-P4): what pauses the intake, what opens it again, and what the log says
 * of it. Every collaborator is a fake that records its calls; the times are the test's.
 */
class PhotoHealthProbesTest {

    private static final Instant NOW = Instant.parse("2026-12-22T08:00:00Z");
    private static final Duration TEN_MINUTES = Duration.ofMinutes(10);
    private static final List<String> STORE_PROBE = List.of("store.probe QUARANTINE", "store.probe MEDIA");
    private static final List<String> ALL_PROBES = List.of("store.probe QUARANTINE", "store.probe MEDIA", "scanner.probe",
            "processor.probe");
    private static final ProbeRun PASSED = new ProbeRun(true, null);
    /** Text of an exception; no line may hold it. */
    private static final String PRIVATE_TEXT = "refused quarantine-key-00000001";

    /** What the store, the scanner and the processor were asked. */
    private final List<String> asked = new ArrayList<>();
    private final InMemoryMediaStore store = new InMemoryMediaStore(asked);
    private final ScriptedScanner scanner = new ScriptedScanner(asked);
    private final ScriptedNormalizer normalizer = new ScriptedNormalizer(asked);
    private final ListingPhotoClients clients = new ListingPhotoClients(store, scanner, normalizer);
    private final PhotoProcessingReadiness readiness = new PhotoProcessingReadiness(clients);
    private final InMemoryPhotoIntakeHealthRepository health = new InMemoryPhotoIntakeHealthRepository();
    private final InMemoryListingPhotoReadCountRepository readCounts = new InMemoryListingPhotoReadCountRepository();
    private final InMemoryListingPhotoJobRepository jobs = new InMemoryListingPhotoJobRepository();
    private final PhotoHealthProbes probes = probesOver(clients);
    private final Logger logger = (Logger) LoggerFactory.getLogger(PhotoHealthProbes.class);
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

    // the probes and their results

    @Test
    void runAll_allPass_eachAskedOnceInOrder() {
        assertEquals(PASSED, probes.runAll(NOW));

        assertEquals(ALL_PROBES, asked);
        assertEquals(NOW, health.row().lastProbeOkAtOrNull());
        assertEquals(0, health.row().failureSeq());
        assertEquals(List.of(), lines());
    }

    /** No scanner and no processor are there to ask while the processing is off. */
    @Test
    void runAll_processingOff_onlyTheStore() {
        ProbeRun run = probesOver(new ListingPhotoClients(store, null, null)).runAll(NOW);

        assertEquals(PASSED, run);
        assertEquals(STORE_PROBE, asked);
    }

    @Test
    void runAll_wrongAnswer_pausesAtOnce() {
        normalizer.probe = () -> ProbeResult.WRONG_ANSWER;
        assertEquals(new ProbeRun(false, PROCESSOR), probes.runAll(NOW));
        assertPaused(PROCESSOR, NOW);
        assertEquals(1, health.row().failureSeq());

        // two at once: the first in the order of the probes is named, and the pause keeps its start
        scanner.probe = () -> ProbeResult.WRONG_ANSWER;
        assertEquals(new ProbeRun(false, SCANNER), probes.runAll(NOW.plusSeconds(60)));
        assertPaused(PROCESSOR, NOW);
        assertEquals(3, health.row().failureSeq());
    }

    @Test
    void runAll_incomplete_pausesOnTheSecondInARow() {
        scanner.probe = () -> ProbeResult.INCOMPLETE;

        assertEquals(new ProbeRun(false, null), probes.runAll(NOW));
        assertNull(health.row().intakePausedSinceOrNull(), "one probe without an answer pauses nothing");
        assertEquals(1, health.row().failureSeq(), "and still is a failure");
        assertEquals(NOW, health.row().lastFailureAtOrNull());

        assertEquals(new ProbeRun(false, SCANNER), probes.runAll(NOW.plusSeconds(300)));
        assertPaused(SCANNER, NOW.plusSeconds(300));
        assertEquals(2, health.row().failureSeq());
    }

    @Test
    void runAll_passBetweenTwoIncompletes_countStartsOver() {
        scanner.probe = () -> ProbeResult.INCOMPLETE;
        probes.runAll(NOW);
        scanner.probe = () -> ProbeResult.PASSED;
        probes.runAll(NOW.plusSeconds(300));
        scanner.probe = () -> ProbeResult.INCOMPLETE;

        assertEquals(new ProbeRun(false, null), probes.runAll(NOW.plusSeconds(600)));

        assertNull(health.row().intakePausedSinceOrNull());
    }

    @Test
    void runAll_storeException_wrongOrIncompleteByItsCode() {
        store.onCall = failing(new StoreUnavailableException(StoreUnavailableException.CONNECTION));
        assertEquals(new ProbeRun(false, null), probes.runAll(NOW));
        assertNull(health.row().intakePausedSinceOrNull());

        store.onCall = call -> { };
        assertEquals(PASSED, probes.runAll(NOW.plusSeconds(300)));

        store.onCall = failing(new IllegalStateException(PRIVATE_TEXT));
        assertEquals(new ProbeRun(false, null), probes.runAll(NOW.plusSeconds(600)));
        store.onCall = call -> { };
        assertEquals(PASSED, probes.runAll(NOW.plusSeconds(900)));

        // the media bucket answers wrongly, the quarantine rightly
        store.onCall = call -> {
            if (call.endsWith("MEDIA")) {
                throw new StoreUnavailableException(StoreUnavailableException.WRONG_ANSWER);
            }
        };
        assertEquals(new ProbeRun(false, STORE), probes.runAll(NOW.plusSeconds(1_200)));
        assertPaused(STORE, NOW.plusSeconds(1_200));
    }

    /** The next claim of a photo asks both clients again, although they passed a moment ago. */
    @Test
    void runAll_scannerOrProcessorNotPassed_passDropped() {
        for (boolean ofScanner : List.of(true, false)) {
            assertTrue(readiness.open(NOW));
            if (ofScanner) {
                scanner.probe = () -> ProbeResult.INCOMPLETE;
            } else {
                normalizer.probe = () -> ProbeResult.INCOMPLETE;
            }
            probes.runAll(NOW);
            scanner.probe = () -> ProbeResult.PASSED;
            normalizer.probe = () -> ProbeResult.PASSED;
            asked.clear();

            assertTrue(readiness.open(NOW.plusSeconds(1)));

            assertEquals(List.of("scanner.probe", "processor.probe"), asked);
        }
        // the store is no part of that gate
        store.onCall = failing(new StoreUnavailableException(StoreUnavailableException.CONNECTION));
        probes.runAll(NOW.plusSeconds(2));
        asked.clear();
        assertTrue(readiness.open(NOW.plusSeconds(3)));
        assertEquals(List.of(), asked);
    }

    /** ADR-011: no transaction is open while the store, the scanner or the processor is asked; every write has its own. */
    @Test
    void runAll_anyProbe_noTransactionOpen() {
        probes.runAll(NOW);
        scanner.probe = () -> ProbeResult.WRONG_ANSWER;
        normalizer.probe = () -> ProbeResult.INCOMPLETE;
        probes.runAll(NOW.plusSeconds(300));
        probes.failed(STORE, NOW.plusSeconds(400));
        probes.poll(NOW.plusSeconds(400));

        assertEquals(List.of(), asked.stream().filter(call -> call.endsWith(InMemoryMediaStore.IN_TRANSACTION)).toList());
        assertEquals(List.of(), health.calls().stream()
                .filter(call -> !call.endsWith(InMemoryMediaStore.IN_TRANSACTION)).toList());
        assertFalse(health.calls().isEmpty());
    }

    // a failure of a run, an upload or a read asks for a probe

    @Test
    void failed_thenPoll_probedOnceAMinute() {
        probes.failed(STORE, NOW);
        assertEquals(1, health.row().failureSeq());
        assertEquals(NOW, health.row().lastFailureAtOrNull());
        assertEquals(List.of(), asked, "the caller does not wait for a probe");

        probes.poll(NOW);
        assertEquals(STORE_PROBE, asked);

        asked.clear();
        probes.failed(STORE, NOW.plusSeconds(10));
        probes.poll(NOW.plusSeconds(10));
        probes.poll(NOW.plusSeconds(59));
        assertEquals(List.of(), asked, "at most once a minute");
        assertEquals(2, health.row().failureSeq());

        probes.poll(NOW.plusSeconds(60));
        assertEquals(STORE_PROBE, asked, "the question of before is still open");

        asked.clear();
        probes.poll(NOW.plusSeconds(600));
        assertEquals(List.of(), asked, "and is answered now");
    }

    @Test
    void failed_incompleteProbe_askedAgainAfterFortySeconds() {
        scanner.probe = () -> ProbeResult.INCOMPLETE;
        probes.failed(SCANNER, NOW);
        probes.poll(NOW);
        assertEquals(List.of("scanner.probe"), asked);
        assertNull(health.row().intakePausedSinceOrNull());

        probes.poll(NOW.plusSeconds(39));
        assertEquals(1, asked.size());
        probes.poll(NOW.plusSeconds(40));
        assertEquals(2, asked.size());
        assertPaused(SCANNER, NOW.plusSeconds(40));

        scanner.probe = () -> ProbeResult.PASSED;
        probes.poll(NOW.plusSeconds(80));
        assertEquals(3, asked.size());
        probes.poll(NOW.plusSeconds(600));
        assertEquals(3, asked.size(), "a probe that passed is not asked again by itself");
        assertPaused(SCANNER, NOW.plusSeconds(40));
    }

    @Test
    void poll_nothingAsked_noClientAsked() {
        probes.poll(NOW);
        probes.poll(NOW.plusSeconds(3_600));

        assertEquals(List.of(), asked);
        assertEquals(List.of(), health.calls());
    }

    /** The run of the photos never waits behind the sweep's probes. */
    @Test
    void poll_whileAnotherProbeRuns_returnsAtOnce() throws Exception {
        CountDownLatch probing = new CountDownLatch(1);
        CountDownLatch answer = new CountDownLatch(1);
        scanner.probe = () -> {
            probing.countDown();
            await(answer);
            return ProbeResult.PASSED;
        };
        probes.failed(PROCESSOR, NOW);
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<ProbeRun> sweep = executor.submit(() -> probes.runAll(NOW));
            await(probing);
            try {
                assertTimeoutPreemptively(Duration.ofSeconds(10), () -> probes.poll(NOW));
                assertFalse(asked.contains("processor.probe"));
            } finally {
                answer.countDown();
            }
            assertEquals(PASSED, sweep.get(20, TimeUnit.SECONDS));
        }
        assertEquals(ALL_PROBES, asked);
    }

    /** Plan E06S13-P4: a 503 of an upload never becomes a 500 because the health row is away too. */
    @Test
    void failed_databaseAway_callerNotDisturbed() {
        health.onCall = failing(new IllegalStateException(PRIVATE_TEXT));
        readCounts.onCall = failing(new IllegalStateException(PRIVATE_TEXT));
        jobs.put(job(NOW.minus(TEN_MINUTES)));

        assertAll(
                () -> assertDoesNotThrow(() -> probes.failed(STORE, NOW)),
                () -> assertDoesNotThrow(() -> probes.poll(NOW)),
                () -> assertEquals(STORE_PROBE, asked, "the store is asked all the same"),
                () -> assertDoesNotThrow(() -> probes.beat(NOW)),
                () -> assertEquals(-1, assertDoesNotThrow(() -> probes.beginSweep().failureSeq())),
                () -> assertEquals(PASSED, assertDoesNotThrow(() -> probes.runAll(NOW))),
                () -> assertDoesNotThrow(() -> closeSweep(-1, PASSED, 1, 1, NOW)));

        assertFalse(lines().isEmpty());
        assertTrue(log.list.stream().allMatch(line -> line.getLevel() == Level.WARN
                && line.getFormattedMessage().contains("IllegalStateException")), lines().toString());
        assertNoPrivateText();
    }

    @Test
    void beat_manyRuns_oneWriteAMinute() {
        for (int second = 0; second < 120; second += 5) {
            probes.beat(NOW.plusSeconds(second));
        }

        assertEquals(2, health.calls().stream().filter(call -> call.startsWith("health.recordBeat")).count());
        assertEquals(NOW.plusSeconds(60), health.row().lastWorkerBeatAtOrNull());
    }

    // the close of a sweep

    @Test
    void finishSweep_cleanAndUnchanged_opensOneInfoLine() {
        paused(NOT_STARTED, 4);
        readCounts.put("01USER", "FULL", NOW.minus(Duration.ofHours(3)), 7);
        readCounts.put("01USER", "FULL", NOW.minus(Duration.ofHours(2)), 8);

        sweep(NOW, 0, 0);

        assertNull(health.row().intakePausedSinceOrNull());
        assertNull(health.row().pauseReasonOrNull());
        assertEquals(NOW, health.row().lastSweepOkAtOrNull());
        assertEquals(0, readCounts.reads("01USER", "FULL", NOW.minus(Duration.ofHours(3))));
        assertEquals(8, readCounts.reads("01USER", "FULL", NOW.minus(Duration.ofHours(2))));
        assertEquals(List.of(OPENED), lines());

        sweep(NOW.plusSeconds(300), 0, 0);
        assertEquals(List.of(OPENED), lines(), "an open intake is not opened again");
    }

    @Test
    void finishSweep_eachPauseCause_staysPaused() {
        assertStaysPaused(DELETION_OVERDUE, () -> closeSweep(4, PASSED, 1, 0, NOW));
        assertStaysPaused(DELETION_OVERDUE, () -> closeSweep(4, PASSED, 0, 1, NOW));
        assertStaysPaused(PROCESSING_OFF, () -> probesOver(new ListingPhotoClients(store, null, null))
                .finishSweep(new SweepOutcome(4, true, PASSED, 0, 0), NOW));
        assertStaysPaused(SCANNER, () -> closeSweep(4, new ProbeRun(false, SCANNER), 0, 0, NOW));
        jobs.put(job(NOW.minus(TEN_MINUTES)));
        assertStaysPaused(WORKER_STALE, () -> closeSweep(4, PASSED, 0, 0, NOW));
    }

    /** A probe that gave no answer once pauses nothing, and still no sweep with it opens the intake. */
    @Test
    void finishSweep_probeNotPassedOnce_staysAsItWas() {
        paused(NOT_STARTED, 4);

        closeSweep(4, new ProbeRun(false, null), 0, 0, NOW);

        assertEquals(NOT_STARTED, health.row().pauseReasonOrNull());
        assertEquals(4, health.row().failureSeq());
        assertEquals(NOW, health.row().lastSweepOkAtOrNull());
    }

    @Test
    void finishSweep_workerSign_eachCase() {
        Instant oldSign = NOW.minus(TEN_MINUTES);
        Instant freshSign = oldSign.plusSeconds(1);
        jobs.put(job(NOW.minus(TEN_MINUTES)));
        assertEquals(WORKER_STALE, reasonAfterSweep(oldSign), "due for 10 minutes, the last sign old");
        assertNull(reasonAfterSweep(freshSign), "due for 10 minutes, the last sign fresh");

        jobs.put(job(NOW.minus(TEN_MINUTES).plusSeconds(1)));
        assertNull(reasonAfterSweep(oldSign), "due for less than 10 minutes");

        jobs.put(job(NOW.plusSeconds(120)));
        assertNull(reasonAfterSweep(oldSign), "a run holds the photo: its lease ends later");

        jobs.put(new Job("01PHOTO", "01SALE", false, 1, 0, NOW.minus(TEN_MINUTES), null, null, null, NOW));
        assertNull(reasonAfterSweep(oldSign), "no job waits");
    }

    /** Spec 5.5: a step that broke off leaves the time of the last sweep, so the intake closes by itself after 10 minutes. */
    @Test
    void finishSweep_unfinishedSweep_sweepTimeKept() {
        Instant before = NOW.minusSeconds(300);
        health.put(new PhotoIntakeHealth(4, null, before, null, null, NOW.minusSeconds(900), NOT_STARTED));
        readCounts.put("01USER", "FULL", NOW.minus(Duration.ofHours(3)), 7);

        probes.finishSweep(new SweepOutcome(4, false, PASSED, 0, 0), NOW);

        assertEquals(before, health.row().lastSweepOkAtOrNull());
        assertEquals(NOT_STARTED, health.row().pauseReasonOrNull());
        assertEquals(0, readCounts.reads("01USER", "FULL", NOW.minus(Duration.ofHours(3))), "the old counts go all the same");
    }

    /** The row could not be read when the sweep began, so nobody knows whether something failed since. */
    @Test
    void finishSweep_countsUnreadable_neverOpens() {
        paused(NOT_STARTED, 4);
        health.onCall = failing(new IllegalStateException(PRIVATE_TEXT));
        long atStart = probes.beginSweep().failureSeq();
        health.onCall = call -> { };

        closeSweep(atStart, PASSED, 0, 0, NOW);

        assertEquals(-1, atStart);
        assertEquals(NOT_STARTED, health.row().pauseReasonOrNull());
        assertEquals(NOW, health.row().lastSweepOkAtOrNull());
    }

    // the log lines of plan E06S13-P4

    @Test
    void logLines_probePauseOpen_codesOnly() {
        store.onCall = failing(new IllegalStateException(PRIVATE_TEXT));
        sweep(NOW, 0, 0);
        sweep(NOW.plusSeconds(300), 0, 0);
        store.onCall = call -> { };
        sweep(NOW.plusSeconds(600), 0, 0);

        String notPassed = "WARN The STORE probe of the listing photos did not pass (INCOMPLETE)";
        assertEquals(List.of(notPassed, notPassed, pausedLine("STORE"), OPENED), lines());
        assertNoPrivateText();
    }

    @Test
    void logLines_samePauseAgain_noSecondError() {
        scanner.probe = () -> ProbeResult.WRONG_ANSWER;
        sweep(NOW, 0, 0);
        sweep(NOW.plusSeconds(300), 0, 0);
        assertEquals(List.of(pausedLine("SCANNER")), errors());

        scanner.probe = () -> ProbeResult.PASSED;
        sweep(NOW.plusSeconds(600), 0, 1);
        sweep(NOW.plusSeconds(900), 0, 1);
        assertEquals(List.of(pausedLine("SCANNER"), overdueLine(0, 1)), errors());
    }

    /** The probe's pause and the cause's take turns in the row, and still the cause is said once. */
    @Test
    void logLines_probeAndCauseTogether_oneErrorOverTwoSweeps() {
        store.onCall = failing(new StoreUnavailableException(StoreUnavailableException.WRONG_ANSWER));
        sweep(NOW, 0, 1);
        sweep(NOW.plusSeconds(300), 0, 1);

        assertEquals(List.of(overdueLine(0, 1)), errors());
        assertPaused(DELETION_OVERDUE, NOW);
    }

    @Test
    void logLines_moreCopiesOverdue_secondErrorWithTheNewCount() {
        sweep(NOW, 1, 1);
        sweep(NOW.plusSeconds(300), 1, 2);
        sweep(NOW.plusSeconds(600), 0, 1);
        sweep(NOW.plusSeconds(900), 1, 1);

        assertEquals(List.of(overdueLine(1, 1), overdueLine(1, 2), overdueLine(1, 1)), errors());
    }

    @Test
    void logLines_pollBetweenTwoSweeps_noErrorOfItsOwn() {
        sweep(NOW, 0, 1);
        store.onCall = failing(new StoreUnavailableException(StoreUnavailableException.WRONG_ANSWER));
        probes.failed(STORE, NOW.plusSeconds(100));
        probes.poll(NOW.plusSeconds(100));
        assertPaused(STORE, NOW);
        store.onCall = call -> { };
        sweep(NOW.plusSeconds(300), 0, 1);

        assertEquals(List.of(overdueLine(0, 1)), errors());
        assertPaused(DELETION_OVERDUE, NOW);
    }

    /** A pause found between two sweeps while the intake was open is said at once, and the next sweep does not repeat it. */
    @Test
    void logLines_pollPausesAnOpenIntake_oneError() {
        store.onCall = failing(new StoreUnavailableException(StoreUnavailableException.WRONG_ANSWER));
        probes.failed(STORE, NOW);
        probes.poll(NOW);
        assertEquals(List.of(pausedLine("STORE")), errors());

        sweep(NOW.plusSeconds(200), 0, 0);
        assertEquals(List.of(pausedLine("STORE")), errors());
    }

    @Test
    void logLines_pauseNotWritten_errorOnlyOnceWritten() {
        health.onCall = call -> {
            if (call.startsWith("health.pause")) {
                throw new IllegalStateException(PRIVATE_TEXT);
            }
        };
        sweep(NOW, 0, 2);
        assertEquals(List.of(), errors());
        assertNull(health.row().intakePausedSinceOrNull());

        health.onCall = call -> { };
        sweep(NOW.plusSeconds(300), 0, 2);
        assertEquals(List.of(overdueLine(0, 2)), errors());
    }

    /** Another instance ended the pause this one had said, so the next pause is a new one. */
    @Test
    void logLines_openedByAnotherInstance_pauseSaidAgain() {
        scanner.probe = () -> ProbeResult.WRONG_ANSWER;
        sweep(NOW, 0, 0);
        assertTrue(health.finishSweep(health.row().failureSeq(), true, NOW.plusSeconds(100)));

        sweep(NOW.plusSeconds(300), 0, 0);

        assertEquals(List.of(pausedLine("SCANNER"), pausedLine("SCANNER")), errors());
    }

    // ==================== helpers ====================

    private static final String OPENED = "INFO Listing takes photos again: a clean sweep ended the pause";

    private static String pausedLine(String reason) {
        return "ERROR Listing takes no photos now: the intake is paused (" + reason + ")";
    }

    private static String overdueLine(int sources, int copies) {
        return "ERROR Listing takes no photos now: the intake is paused (DELETION_OVERDUE); " + sources + " sources and "
                + copies + " copies could not be deleted in time";
    }

    private PhotoHealthProbes probesOver(ListingPhotoClients clientsOfTheProbes) {
        return new PhotoHealthProbes(clientsOfTheProbes, readiness, health, readCounts, jobs,
                new TransactionTemplate(new NoDatabaseTransactions()));
    }

    /** One sweep as the sweep service runs it, with what its steps found overdue. */
    private void sweep(Instant now, int sourcesOverdue, int copiesOverdue) {
        long atStart = probes.beginSweep().failureSeq();
        closeSweep(atStart, probes.runAll(now), sourcesOverdue, copiesOverdue, now);
    }

    private void closeSweep(long atStart, ProbeRun run, int sourcesOverdue, int copiesOverdue, Instant now) {
        probes.finishSweep(new SweepOutcome(atStart, true, run, sourcesOverdue, copiesOverdue), now);
    }

    private void paused(PhotoPauseReason reason, long failureSeq) {
        health.put(new PhotoIntakeHealth(failureSeq, null, null, null, null, NOW.minusSeconds(900), reason));
    }

    private void assertStaysPaused(PhotoPauseReason reason, Executable close) {
        paused(NOT_STARTED, 4);
        assertDoesNotThrow(close);
        assertPaused(reason, NOW.minusSeconds(900));
        assertEquals(NOW, health.row().lastSweepOkAtOrNull(), "the sweep itself did all its steps");

        // the row does not take the pause, so no failure is counted: the cause alone keeps the sweep from opening
        paused(NOT_STARTED, 4);
        health.onCall = call -> {
            if (call.startsWith("health.pause")) {
                throw new IllegalStateException(PRIVATE_TEXT);
            }
        };
        assertDoesNotThrow(close);
        assertPaused(NOT_STARTED, NOW.minusSeconds(900));
        assertEquals(NOW, health.row().lastSweepOkAtOrNull());
        health.onCall = call -> { };
    }

    /** The reason of the pause after a clean sweep over a paused row with that sign of the worker; null when it opened. */
    private PhotoPauseReason reasonAfterSweep(Instant beatAt) {
        health.put(new PhotoIntakeHealth(4, null, null, null, beatAt, NOW.minusSeconds(900), NOT_STARTED));
        closeSweep(4, PASSED, 0, 0, NOW);
        return health.row().pauseReasonOrNull();
    }

    private void assertPaused(PhotoPauseReason reason, Instant since) {
        assertEquals(reason, health.row().pauseReasonOrNull());
        assertEquals(since, health.row().intakePausedSinceOrNull());
    }

    private static Job job(Instant dueAt) {
        return new Job("01PHOTO", "01SALE", true, 0, 0, dueAt, null, null, null, null);
    }

    private static Consumer<String> failing(RuntimeException failure) {
        return call -> {
            throw failure;
        };
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(20, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private List<String> lines() {
        return log.list.stream().map(line -> line.getLevel() + " " + line.getFormattedMessage()).toList();
    }

    private List<String> errors() {
        return lines().stream().filter(line -> line.startsWith("ERROR")).toList();
    }

    private void assertNoPrivateText() {
        assertTrue(log.list.stream().allMatch(line -> line.getThrowableProxy() == null
                && !line.getFormattedMessage().contains(PRIVATE_TEXT)), lines().toString());
    }
}
