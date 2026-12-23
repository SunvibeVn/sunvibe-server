package vn.sunvibe.listing.core.application.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.listing.core.application.shared.ListingPhotoClients;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.application.shared.PhotoProcessingReadiness;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhotoVariant;
import vn.sunvibe.listing.core.domain.model.photo.PhotoJobErrorCode;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.policy.photo.PhotoProcessingPolicy;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoJobRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoJobRepository.Job;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryMediaStore;
import vn.sunvibe.listing.core.testsupport.NoDatabaseTransactions;
import vn.sunvibe.listing.core.testsupport.PhotoFixtures;
import vn.sunvibe.listing.core.testsupport.ProbedIntake;
import vn.sunvibe.listing.core.testsupport.ScriptedNormalizer;
import vn.sunvibe.listing.core.testsupport.ScriptedScanner;
import vn.sunvibe.media.common.MediaStatusReason;
import vn.sunvibe.media.common.ProbeResult;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.media.processor.ImageNormalizer.NormalizeResult;
import vn.sunvibe.media.processor.ProcessorUnavailableException;
import vn.sunvibe.media.scan.MalwareScanner.ScanVerdict;
import vn.sunvibe.media.scan.ScannerSilentException;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.StoreUnavailableException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The run that checks one received photo (listing-publish E06-S12 spec 5.6; S12-AC-5 to AC-9): what ends it and how, what
 * is tried again, which objects stay and which go, and that a run which lost its job commits nothing.
 */
class ListingPhotoProcessingServiceTest {

    private static final Instant RECEIVED = Instant.parse("2026-11-10T08:00:00Z");
    private static final Instant NOW = RECEIVED.plusSeconds(10);
    private static final String PHOTO = PhotoFixtures.photoId(1);
    private static final String UPLOAD_TOKEN = "01JUPLOADTOKEN000000000001";
    private static final String KEY = PHOTO + "/" + UPLOAD_TOKEN;
    private static final String CAPTION = "Phong ngu nhin ra vuon";
    private static final byte[] SOURCE = "the bytes the Sale uploaded".getBytes(StandardCharsets.UTF_8);

    private final Logger logger = (Logger) LoggerFactory.getLogger(ListingPhotoProcessingService.class);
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
    void processNext_noDueJob_falseWithoutProbe() {
        World world = new World();
        world.now = RECEIVED.minusMillis(1);

        assertFalse(world.service.processNext());

        assertEquals(List.of("existsDue"), world.calls);
    }

    @Test
    void processNext_gateClosed_falseNothingClaimed() {
        World world = new World();
        world.scanner.probe = () -> ProbeResult.INCOMPLETE;

        assertFalse(world.service.processNext());

        assertEquals(List.of("existsDue", "scanner.probe"), world.calls);
        assertEquals(0, world.job().attempts());
    }

    @Test
    void processNext_validPhoto_readyThreeVariantsSourceDeleted() {
        World world = new World();

        assertTrue(world.service.processNext());

        assertEquals(List.of("existsDue", "scanner.probe", "processor.probe", "claimNext",
                "store.get QUARANTINE " + KEY, "processor.detect", "renew", "scanner.scan", "renew",
                "processor.normalize", "renew", "store.put MEDIA " + PHOTO + "/1/FULL",
                "store.put MEDIA " + PHOTO + "/1/PREVIEW", "store.put MEDIA " + PHOTO + "/1/THUMBNAIL", "finish",
                "store.delete QUARANTINE " + KEY), world.calls);
        assertArrayEquals(SOURCE, world.scanner.scanned);
        assertArrayEquals(SOURCE, world.normalizer.received);

        assertEquals(PhotoStatus.READY, world.photo().status());
        assertEquals(NOW, world.photo().finishedAtOrNull());
        assertEquals(ScriptedNormalizer.VARIANTS.stream().map(variant -> new ListingPhotoVariant(variant.kind(), 1,
                sha256(variant.jpeg()), variant.jpeg().length, variant.width(), variant.height(),
                ScriptedNormalizer.VERSION, NOW)).toList(), world.photos.variantsOf(PHOTO));
        ScriptedNormalizer.VARIANTS.forEach(variant -> assertArrayEquals(variant.jpeg(),
                world.store.bytes(Bucket.MEDIA, PhotoObjectKeys.variant(PHOTO, 1, variant.kind()))));
        assertEquals(List.of(), world.store.keys(Bucket.QUARANTINE));
        assertDone(world, null);
    }

    /** Six runs died without a word: the photo ends without a seventh try, and its source goes unread. */
    @Test
    void processNext_seventhAttempt_failedAttemptsUsedUpUnread() {
        World world = new World();
        world.attemptsBefore(6, 0);

        assertTrue(world.service.processNext());

        assertEquals(List.of("existsDue", "scanner.probe", "processor.probe", "claimNext", "finish",
                "store.delete QUARANTINE " + KEY), world.calls);
        assertFailed(world, PhotoJobErrorCode.ATTEMPTS_USED_UP);
    }

    @Test
    void processNext_photoFinishedAlready_jobClosedNotWaiting() {
        World world = new World();
        world.photos.finishFailed(PHOTO, RECEIVED.plusSeconds(5));

        assertTrue(world.service.processNext());

        assertDone(world, PhotoJobErrorCode.NOT_WAITING);
        assertEquals(PhotoStatus.FAILED, world.photo().status());
        assertEquals(RECEIVED.plusSeconds(5), world.photo().finishedAtOrNull());
        assertFalse(world.calls.stream().anyMatch(call -> call.startsWith("store.")), world.calls.toString());
    }

    @Test
    void processNext_sourceFiftyMinutesOld_failedExpired() {
        World justInTime = new World();
        justInTime.now = RECEIVED.plus(Duration.ofMinutes(50)).minusMillis(1);
        assertTrue(justInTime.service.processNext());
        assertEquals(PhotoStatus.READY, justInTime.photo().status());

        World tooOld = new World();
        tooOld.now = RECEIVED.plus(Duration.ofMinutes(50));
        assertTrue(tooOld.service.processNext());

        assertFailed(tooOld, PhotoJobErrorCode.SOURCE_EXPIRED);
        assertFalse(tooOld.calls.contains("store.get QUARANTINE " + KEY));
    }

    @Test
    void processNext_sourceMissing_failed() {
        World world = new World();
        world.store.delete(Bucket.QUARANTINE, KEY);

        assertTrue(world.service.processNext());

        assertFailed(world, PhotoJobErrorCode.SOURCE_MISSING);
    }

    /** No answer, and a connection that breaks while the source is read. */
    @Test
    void processNext_storeDownOnRead_retried() {
        World down = new World();
        down.store.onCall = failingAt("store.get");
        assertTrue(down.service.processNext());
        assertRetried(down, PhotoJobErrorCode.STORE_UNAVAILABLE, 1, 0, Duration.ofSeconds(30));

        World broken = new World();
        broken.store.readBreaks = true;
        assertTrue(broken.service.processNext());
        assertRetried(broken, PhotoJobErrorCode.STORE_UNAVAILABLE, 1, 0, Duration.ofSeconds(30));
    }

    @Test
    void processNext_hashDiffers_failedOneErrorLine() {
        World world = new World();
        byte[] altered = SOURCE.clone();
        altered[0]++;
        world.source(altered);

        assertTrue(world.service.processNext());

        assertFailed(world, PhotoJobErrorCode.SOURCE_HASH_MISMATCH);
        assertEquals(1, linesAt(Level.ERROR).size());
        assertTrue(linesAt(Level.ERROR).getFirst().contains(PHOTO));
        assertFalse(world.calls.contains("processor.detect"));
    }

    /** Whatever lies under the key, the run holds no more than the photo's size and one byte. */
    @Test
    void processNext_sourceLongerThanRecord_boundedReadThenFailed() {
        World world = new World();
        world.source(Arrays.copyOf(SOURCE, 1_000_000));

        assertTrue(world.service.processNext());

        assertEquals(SOURCE.length + 1L, world.store.bytesRead);
        assertFailed(world, PhotoJobErrorCode.SOURCE_HASH_MISMATCH);
    }

    @Test
    void processNext_noSupportedFormat_rejected() {
        World world = new World();
        world.normalizer.format = Optional::empty;

        assertTrue(world.service.processNext());

        assertRejected(world, PhotoRejectionReason.UNSUPPORTED_FORMAT);
        assertFalse(world.calls.contains("scanner.scan"));
    }

    @Test
    void processNext_processorDown_retriedPassDropped() {
        World atDetect = new World();
        atDetect.normalizer.format = () -> {
            throw new ProcessorUnavailableException("CONNECTION");
        };
        assertRetriedPassDropped(atDetect, PhotoJobErrorCode.PROCESSOR_UNAVAILABLE);

        World atNormalize = new World();
        atNormalize.normalizer.result = () -> {
            throw new ProcessorUnavailableException("CONNECTION");
        };
        assertRetriedPassDropped(atNormalize, PhotoJobErrorCode.PROCESSOR_UNAVAILABLE);
    }

    @Test
    void processNext_malware_rejectedOneWarnLine() {
        World world = new World();
        world.scanner.verdict = () -> ScanVerdict.FOUND;

        assertTrue(world.service.processNext());

        assertRejected(world, PhotoRejectionReason.MALWARE_DETECTED);
        assertFalse(world.calls.contains("processor.normalize"));
        assertEquals(1, linesAt(Level.WARN).size());
        assertTrue(linesAt(Level.WARN).getFirst().contains(PHOTO));
    }

    @Test
    void processNext_scanCondition_twoRetriesThenRejected() {
        World world = new World();
        world.scanner.verdict = () -> ScanVerdict.perFileCondition("LIMIT");

        assertTrue(world.service.processNext());
        assertRetried(world, PhotoJobErrorCode.SCAN_CONDITION, 1, 1, Duration.ofSeconds(30));

        world.now = world.job().dueAt();
        assertTrue(world.service.processNext());
        assertRetried(world, PhotoJobErrorCode.SCAN_CONDITION, 2, 2, Duration.ofMinutes(1));

        world.now = world.job().dueAt();
        assertTrue(world.service.processNext());
        assertRejected(world, PhotoRejectionReason.SCAN_LIMIT_EXCEEDED);
    }

    @Test
    void processNext_scannerSilent_retriedPassDropped() {
        World world = new World();
        world.scanner.verdict = () -> {
            throw new ScannerSilentException();
        };

        assertRetriedPassDropped(world, PhotoJobErrorCode.SCANNER_SILENT);
    }

    @Test
    void processNext_normalizerRejects_mappedReason() {
        for (MediaStatusReason reason : MediaStatusReason.values()) {
            World world = new World();
            world.normalizer.result = () -> new NormalizeResult.Rejected(reason);

            assertTrue(world.service.processNext());

            assertRejected(world, PhotoRejectionReason.valueOf(reason.name()));
        }
    }

    @Test
    void processNext_processorLimit_oneRetryThenUnreadable() {
        World world = new World();
        world.normalizer.result = NormalizeResult.LimitHit::new;

        assertTrue(world.service.processNext());
        assertRetried(world, PhotoJobErrorCode.PROCESSOR_LIMIT, 1, 1, Duration.ofSeconds(30));

        world.now = world.job().dueAt();
        assertTrue(world.service.processNext());
        assertRejected(world, PhotoRejectionReason.UNREADABLE);
    }

    @Test
    void processNext_outputRefused_failed() {
        World world = new World();
        world.normalizer.result = () -> new NormalizeResult.Failed("OUTPUT_TOO_LARGE");

        assertTrue(world.service.processNext());

        assertFailed(world, PhotoJobErrorCode.PROCESSOR_OUTPUT_REFUSED);
    }

    /** A put without an answer may have written its object; a key of this attempt is this run's, whoever filled it. */
    @Test
    void processNext_putFailsOrKeyExists_ownObjectsDeletedRetried() {
        World answerLost = new World();
        answerLost.store.onCall = call -> {
            if (call.equals("store.put MEDIA " + PHOTO + "/1/PREVIEW")) {
                answerLost.store.stored(Bucket.MEDIA, PHOTO + "/1/PREVIEW", new byte[] {1}, NOW);
                throw new StoreUnavailableException(StoreUnavailableException.CONNECTION);
            }
        };
        assertTrue(answerLost.service.processNext());
        assertRetried(answerLost, PhotoJobErrorCode.STORE_UNAVAILABLE, 1, 0, Duration.ofSeconds(30));
        assertFalse(answerLost.calls.contains("store.put MEDIA " + PHOTO + "/1/THUMBNAIL"));

        World exists = new World();
        exists.store.stored(Bucket.MEDIA, PHOTO + "/1/THUMBNAIL", new byte[] {1}, NOW);
        assertTrue(exists.service.processNext());
        assertRetried(exists, PhotoJobErrorCode.STORE_UNAVAILABLE, 1, 0, Duration.ofSeconds(30));
    }

    @Test
    void processNext_sourceTooOldAtTheFinish_failedVariantsDeleted() {
        World world = new World();
        world.store.onCall = at("store.put MEDIA " + PHOTO + "/1/THUMBNAIL",
                () -> world.now = RECEIVED.plus(Duration.ofMinutes(50)));

        assertTrue(world.service.processNext());

        assertFailed(world, PhotoJobErrorCode.SOURCE_EXPIRED);
        assertEquals(3, world.calls.stream().filter(call -> call.startsWith("store.put")).count());
    }

    /** S12-AC-8: whatever ended the photo without making it READY, neither bucket holds an object of it any more. */
    @Test
    void processNext_rejectedOrFailed_sourceAndOwnVariantsDeleted() {
        Map<String, Consumer<World>> outcomes = new LinkedHashMap<>();
        outcomes.put("no supported format", world -> world.normalizer.format = Optional::empty);
        outcomes.put("malware", world -> world.scanner.verdict = () -> ScanVerdict.FOUND);
        outcomes.put("the third scan condition", world -> {
            world.attemptsBefore(2, 2);
            world.scanner.verdict = () -> ScanVerdict.perFileCondition("LIMIT");
        });
        outcomes.put("a reason of the normalizer",
                world -> world.normalizer.result = () -> new NormalizeResult.Rejected(MediaStatusReason.ANIMATED));
        outcomes.put("the second limit", world -> {
            world.attemptsBefore(1, 1);
            world.normalizer.result = NormalizeResult.LimitHit::new;
        });
        outcomes.put("a hash that differs", world -> world.source(new byte[SOURCE.length]));
        outcomes.put("a source longer than its record", world -> world.source(new byte[SOURCE.length + 1]));
        outcomes.put("a source too old at the start", world -> world.now = RECEIVED.plus(Duration.ofMinutes(50)));
        outcomes.put("a source too old at the finish", world -> world.store.onCall =
                at("store.put MEDIA " + PHOTO + "/1/THUMBNAIL", () -> world.now = RECEIVED.plus(Duration.ofMinutes(50))));
        outcomes.put("an output refused", world -> world.normalizer.result = () -> new NormalizeResult.Failed("X"));
        outcomes.put("the seventh attempt", world -> world.attemptsBefore(6, 0));
        outcomes.put("the sixth attempt that fails", world -> {
            world.attemptsBefore(5, 0);
            world.store.onCall = failingAt("store.put MEDIA " + PHOTO + "/6/PREVIEW");
        });

        outcomes.forEach((name, setUp) -> {
            World world = new World();
            setUp.accept(world);

            assertTrue(world.service.processNext(), name);

            assertTrue(List.of(PhotoStatus.REJECTED, PhotoStatus.FAILED).contains(world.photo().status()), name);
            assertEquals(List.of(), world.store.keys(Bucket.QUARANTINE), name);
            assertEquals(List.of(), world.store.keys(Bucket.MEDIA), name);
        });
    }

    /** S12-AC-9: the step after a lost renewal does not start, and the photo is left to who has the job now. */
    @Test
    void processNext_leaseLostAtEachRenewal_stopsSourceKept() {
        Map<String, String> nextStepAfter = new LinkedHashMap<>();
        nextStepAfter.put("processor.detect", "scanner.scan");
        nextStepAfter.put("scanner.scan", "processor.normalize");
        nextStepAfter.put("processor.normalize", "store.put");

        nextStepAfter.forEach((step, next) -> {
            World world = new World();
            Consumer<String> loseIt = at(step, world::loseTheJob);
            world.normalizer.onCall = loseIt;
            world.scanner.onCall = loseIt;

            assertTrue(world.service.processNext());

            assertFalse(world.calls.stream().anyMatch(call -> call.startsWith(next)), next + " in " + world.calls);
            assertLost(world);
        });
    }

    @Test
    void processNext_leaseLostAtTheFinish_ownVariantsDeletedSourceKept() {
        World world = new World();
        world.store.onCall = at("store.put MEDIA " + PHOTO + "/1/THUMBNAIL", world::loseTheJob);

        assertTrue(world.service.processNext());

        assertTrue(world.calls.contains("finish"));
        assertLost(world);
    }

    /** The job was still this run's, but the photo no longer waited: it stays as somebody else left it. */
    @Test
    void processNext_finishChangesNoPhoto_ownVariantsDeletedSourceKept() {
        World world = new World();
        world.store.onCall = at("store.put MEDIA " + PHOTO + "/1/THUMBNAIL",
                () -> world.photos.finishFailed(PHOTO, NOW.minusSeconds(1)));

        assertTrue(world.service.processNext());

        assertFalse(world.job().pending());
        assertEquals(PhotoStatus.FAILED, world.photo().status());
        assertEquals(List.of(), world.store.keys(Bucket.MEDIA));
        assertEquals(List.of(KEY), world.store.keys(Bucket.QUARANTINE));
    }

    @Test
    void processNext_lastAttemptFails_failedWithItsCode() {
        Map<PhotoJobErrorCode, Consumer<World>> failures = new LinkedHashMap<>();
        failures.put(PhotoJobErrorCode.STORE_UNAVAILABLE, world -> world.store.onCall = failingAt("store.get"));
        failures.put(PhotoJobErrorCode.SCANNER_SILENT, world -> world.scanner.verdict = () -> {
            throw new ScannerSilentException();
        });
        failures.put(PhotoJobErrorCode.SCAN_CONDITION,
                world -> world.scanner.verdict = () -> ScanVerdict.perFileCondition("LIMIT"));
        failures.put(PhotoJobErrorCode.PROCESSOR_UNAVAILABLE, world -> world.normalizer.result = () -> {
            throw new ProcessorUnavailableException("CONNECTION");
        });
        failures.put(PhotoJobErrorCode.PROCESSOR_LIMIT,
                world -> world.normalizer.result = NormalizeResult.LimitHit::new);

        failures.forEach((code, failure) -> {
            World world = new World();
            world.attemptsBefore(5, 0);
            failure.accept(world);

            assertTrue(world.service.processNext());

            assertFailed(world, code);
        });
    }

    /** The outcome may stand in the database, so no object it names may go. */
    @Test
    void processNext_unclearFinish_nothingDeleted() {
        World world = new World();
        world.transactions.unclearAfter = "finish";

        assertTrue(world.service.processNext());

        assertEquals(List.of(KEY), world.store.keys(Bucket.QUARANTINE));
        assertEquals(3, world.store.keys(Bucket.MEDIA).size());
        assertEquals(1, linesAt(Level.ERROR).size());
        assertTrue(linesAt(Level.ERROR).getFirst().contains(PHOTO));
    }

    @Test
    void processNext_deleteFails_outcomeStandsLoggedById() {
        World ready = new World();
        ready.store.onCall = failingAt("store.delete");
        assertTrue(ready.service.processNext());
        assertEquals(PhotoStatus.READY, ready.photo().status());
        assertDone(ready, null);
        assertEquals(1, linesAt(Level.WARN).size());
        assertTrue(linesAt(Level.WARN).getFirst().contains(PHOTO));

        // every object is tried, one that stays does not keep the others
        World expired = new World();
        expired.store.onCall = failingAt("store.delete").andThen(at("store.put MEDIA " + PHOTO + "/1/THUMBNAIL",
                () -> expired.now = RECEIVED.plus(Duration.ofMinutes(50))));
        assertTrue(expired.service.processNext());
        assertEquals(PhotoStatus.FAILED, expired.photo().status());
        assertEquals(4, expired.calls.stream().filter(call -> call.startsWith("store.delete")).count());
    }

    @Test
    void processNext_unexpectedException_loggedJobLeftToItsLease() {
        World world = new World();
        world.scanner.verdict = () -> {
            throw new IllegalStateException("a defect at " + KEY);
        };

        assertTrue(world.service.processNext());

        assertEquals(1, linesAt(Level.ERROR).size());
        assertTrue(linesAt(Level.ERROR).getFirst().contains(PHOTO));
        assertTrue(world.job().pending());
        assertNotNull(world.job().leaseTokenOrNull());
        assertEquals(NOW.plus(PhotoProcessingPolicy.LEASE), world.job().dueAt());
        assertEquals(PhotoStatus.RECEIVED, world.photo().status());
        assertEquals(List.of(KEY), world.store.keys(Bucket.QUARANTINE));
    }

    /** ADR-011: no database transaction is open while the store, the scanner or the processor is asked. */
    @Test
    void processNext_everyClientCall_noTransactionOpen() {
        World ready = new World();
        World retried = new World();
        retried.scanner.verdict = () -> ScanVerdict.perFileCondition("LIMIT");
        World failed = new World();
        failed.attemptsBefore(5, 0);
        failed.store.onCall = failingAt("store.put MEDIA " + PHOTO + "/6/THUMBNAIL");

        for (World world : List.of(ready, retried, failed)) {
            assertTrue(world.service.processNext());

            assertTrue(world.transactions.begun > 0);
            assertEquals(List.of(), world.calls.stream()
                    .filter(call -> call.endsWith(InMemoryMediaStore.IN_TRANSACTION)).toList());
        }
    }

    @Test
    void processNext_everyOutcome_noKeyHashOrCaptionLogged() {
        List<Consumer<World>> runs = List.of(
                world -> { },
                world -> world.scanner.verdict = () -> ScanVerdict.FOUND,
                world -> world.scanner.verdict = () -> ScanVerdict.perFileCondition("LIMIT"),
                world -> world.normalizer.format = Optional::empty,
                world -> world.normalizer.result = () -> new NormalizeResult.Failed("X"),
                world -> world.source(new byte[SOURCE.length]),
                world -> world.store.delete(Bucket.QUARANTINE, KEY),
                world -> world.store.onCall = failingAt("store.get"),
                world -> world.store.onCall = failingAt("store.put"),
                world -> world.store.onCall = failingAt("store.delete"),
                world -> world.store.onCall = at("store.put MEDIA " + PHOTO + "/1/THUMBNAIL", world::loseTheJob),
                world -> world.transactions.unclearAfter = "finish",
                world -> world.photos.finishFailed(PHOTO, NOW),
                world -> world.attemptsBefore(6, 0),
                world -> world.scanner.verdict = () -> {
                    throw new IllegalStateException(KEY + " " + sha256(SOURCE) + " " + CAPTION);
                });
        List<String> forbidden = new ArrayList<>(List.of(PHOTO + "/", UPLOAD_TOKEN, sha256(SOURCE), CAPTION));
        ScriptedNormalizer.VARIANTS.forEach(variant -> forbidden.add(sha256(variant.jpeg())));

        for (Consumer<World> run : runs) {
            log.list.clear();
            World world = new World();
            run.accept(world);
            assertTrue(world.service.processNext());

            assertFalse(log.list.isEmpty(), "every run says what came of it");
            for (ILoggingEvent event : log.list) {
                String line = event.getFormattedMessage()
                        + (event.getThrowableProxy() == null ? "" : event.getThrowableProxy().getMessage());
                assertEquals(List.of(), forbidden.stream().filter(line::contains).toList());
            }
        }
    }

    /** E06-S13 spec 5.5: a probe somebody asked for, the sign of the worker, and from there on as before. */
    @Test
    void processNext_order_pollBeatDueGateClaim() {
        World world = new World(true);
        world.probed.probes.failed(PhotoPauseReason.STORE, NOW);
        world.calls.clear();

        assertTrue(world.service.processNext());

        String inTransaction = InMemoryMediaStore.IN_TRANSACTION;
        assertEquals(List.of("store.probe QUARANTINE", "store.probe MEDIA", "health.recordProbePassed" + inTransaction,
                "health.recordBeat" + inTransaction, "existsDue", "scanner.probe", "processor.probe", "claimNext"),
                world.calls.subList(0, 8));
        assertEquals(NOW, world.probed.health.row().lastWorkerBeatAtOrNull());
    }

    /** A paused intake takes no photo, so an empty queue must not keep its probe from running. */
    @Test
    void processNext_emptyQueue_askedProbeStillRuns() {
        World world = new World();
        world.now = RECEIVED.minusMillis(1);
        world.probed.probes.failed(PhotoPauseReason.SCANNER, world.now);

        assertFalse(world.service.processNext());

        assertEquals(List.of("scanner.probe"), world.probed.probedAndClear());
        assertEquals(world.now, world.probed.health.row().lastWorkerBeatAtOrNull());
        assertEquals(List.of("existsDue"), world.calls);
    }

    /** Also after the last attempt, which ends the photo: the client is as silent as before it. */
    @Test
    void processNext_eachRetryCode_asksItsProbe() {
        List<String> store = List.of("store.probe QUARANTINE", "store.probe MEDIA");
        Map<Consumer<World>, List<String>> probes = new LinkedHashMap<>();
        probes.put(world -> world.store.onCall = failingAt("store.get"), store);
        probes.put(world -> world.store.readBreaks = true, store);
        probes.put(world -> world.store.onCall = failingAt("store.put MEDIA"), store);
        probes.put(world -> {
            world.attemptsBefore(5, 0);
            world.store.onCall = failingAt("store.get");
        }, store);
        probes.put(world -> world.scanner.verdict = () -> {
            throw new ScannerSilentException();
        }, List.of("scanner.probe"));
        probes.put(world -> world.normalizer.format = () -> {
            throw new ProcessorUnavailableException("CONNECTION");
        }, List.of("processor.probe"));
        probes.put(world -> world.normalizer.result = () -> {
            throw new ProcessorUnavailableException("CONNECTION");
        }, List.of("processor.probe"));

        probes.forEach((failure, asked) -> {
            World world = new World();
            failure.accept(world);

            assertTrue(world.service.processNext());

            assertEquals(1, world.probed.health.row().failureSeq(), asked.toString());
            assertEquals(NOW, world.probed.health.row().lastFailureAtOrNull());
            assertEquals(List.of(), world.probed.probedAndClear(), "the run itself does not wait for the probe");

            world.now = NOW.plusSeconds(5);
            assertFalse(world.service.processNext());
            assertEquals(asked, world.probed.probedAndClear());
        });
    }

    /** A bad file pauses nothing, and a source that is not there says nothing about the store. */
    @Test
    void processNext_refusedFile_asksNothing() {
        List<Consumer<World>> files = List.of(
                world -> world.normalizer.format = Optional::empty,
                world -> world.scanner.verdict = () -> ScanVerdict.FOUND,
                world -> world.scanner.verdict = () -> ScanVerdict.perFileCondition("LIMIT"),
                world -> world.normalizer.result = NormalizeResult.LimitHit::new,
                world -> world.normalizer.result = () -> new NormalizeResult.Rejected(MediaStatusReason.ANIMATED),
                world -> world.normalizer.result = () -> new NormalizeResult.Failed("OUTPUT_TOO_LARGE"),
                world -> world.source("another file".getBytes(StandardCharsets.UTF_8)),
                world -> world.store.delete(Bucket.QUARANTINE, KEY));

        for (int file = 0; file < files.size(); file++) {
            World world = new World();
            files.get(file).accept(world);

            assertTrue(world.service.processNext());
            world.now = NOW.plusSeconds(5);
            assertFalse(world.service.processNext());

            assertEquals(0, world.probed.health.row().failureSeq(), "file " + file);
            assertEquals(List.of(), world.probed.probedAndClear(), "file " + file);
        }
    }

    private static void assertDone(World world, PhotoJobErrorCode codeOrNull) {
        assertFalse(world.job().pending());
        assertEquals(codeOrNull, world.job().codeOrNull());
        assertEquals(world.now, world.job().finishedAtOrNull());
    }

    private static void assertRejected(World world, PhotoRejectionReason reason) {
        assertEquals(PhotoStatus.REJECTED, world.photo().status());
        assertEquals(reason, world.photo().rejectionReasonOrNull());
        assertDone(world, null);
        assertNoObject(world);
    }

    private static void assertFailed(World world, PhotoJobErrorCode code) {
        assertEquals(PhotoStatus.FAILED, world.photo().status());
        assertDone(world, code);
        assertNoObject(world);
    }

    private static void assertNoObject(World world) {
        assertEquals(List.of(), world.store.keys(Bucket.QUARANTINE));
        assertEquals(List.of(), world.store.keys(Bucket.MEDIA));
    }

    /** The photo waits on with its source, and the job is due again after the time given. */
    private static void assertRetried(World world, PhotoJobErrorCode code, int attempts, int limitHits,
                                      Duration wait) {
        assertEquals(PhotoStatus.RECEIVED, world.photo().status());
        assertTrue(world.job().pending());
        assertEquals(code, world.job().codeOrNull());
        assertEquals(attempts, world.job().attempts());
        assertEquals(limitHits, world.job().limitHits());
        assertEquals(world.now.plus(wait), world.job().dueAt());
        assertEquals(List.of(KEY), world.store.keys(Bucket.QUARANTINE));
        assertEquals(List.of(), world.store.keys(Bucket.MEDIA));
    }

    /** The next claim asks both probes first, although the last pass is only 30 seconds old. */
    private static void assertRetriedPassDropped(World world, PhotoJobErrorCode code) {
        assertTrue(world.service.processNext());
        assertRetried(world, code, 1, 0, Duration.ofSeconds(30));

        world.now = world.job().dueAt();
        world.calls.clear();
        assertTrue(world.service.processNext());
        assertEquals(List.of("existsDue", "scanner.probe", "processor.probe", "claimNext"), world.calls.subList(0, 4));
    }

    private static void assertLost(World world) {
        assertEquals(PhotoStatus.RECEIVED, world.photo().status());
        assertEquals(World.OTHER_TOKEN, world.job().leaseTokenOrNull());
        assertEquals(List.of(KEY), world.store.keys(Bucket.QUARANTINE));
        assertEquals(List.of(), world.store.keys(Bucket.MEDIA));
    }

    private List<String> linesAt(Level level) {
        return log.list.stream().filter(event -> event.getLevel() == level).map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    /** Runs the effect when that call starts. */
    private static Consumer<String> at(String call, Runnable effect) {
        return started -> {
            if (started.equals(call)) {
                effect.run();
            }
        };
    }

    /** The store does not answer the calls that start so. */
    private static Consumer<String> failingAt(String prefix) {
        return started -> {
            if (started.startsWith(prefix)) {
                throw new StoreUnavailableException(StoreUnavailableException.CONNECTION);
            }
        };
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One received photo with its job and its source, and the clients as a working day has them. */
    private static final class World {

        private static final String OTHER_TOKEN = "01JOTHERRUN000000000000001";

        private final List<String> calls = new ArrayList<>();
        private final InMemoryListingPhotoRepository photos = new InMemoryListingPhotoRepository();
        private final InMemoryListingPhotoJobRepository jobs = new InMemoryListingPhotoJobRepository(calls);
        private final InMemoryMediaStore store = new InMemoryMediaStore(calls);
        private final ScriptedScanner scanner = new ScriptedScanner(calls);
        private final ScriptedNormalizer normalizer = new ScriptedNormalizer(calls);
        private final UnclearTransactions transactions = new UnclearTransactions(calls);
        /** The probes' clients, repositories and transactions are none of the fields above. */
        private final ProbedIntake probed;
        private Instant now = NOW;
        private int tokens;
        private final ListingPhotoProcessingService service;

        private World() {
            this(false);
        }

        /** With one list, what the probes ask and write stands between the calls of the run. */
        private World(boolean oneList) {
            probed = new ProbedIntake(true, oneList ? calls : new ArrayList<>());
            ListingPhoto photo = ListingPhoto.load(PHOTO, PhotoFixtures.LISTING, PhotoFixtures.SALE,
                    PhotoFixtures.uploadKey(1), PhotoFixtures.SALE, PhotoFixtures.CAPTURED_ON, SpaceLabel.BEDROOM,
                    CAPTION, true, true, true, SOURCE.length, sha256(SOURCE), PhotoStatus.RECEIVED,
                    RECEIVED.minusSeconds(60), RECEIVED.minusSeconds(60).plus(ListingPhoto.UPLOAD_WINDOW), null, null,
                    RECEIVED, KEY, null, null);
            photos.put(photo, PhotoFixtures.member(photo));
            attemptsBefore(0, 0);
            source(SOURCE);
            ListingPhotoClients clients = new ListingPhotoClients(store, scanner, normalizer);
            service = new ListingPhotoProcessingService(photos, jobs, clients, new PhotoProcessingReadiness(clients),
                    probed.probes, () -> "01JRUN" + String.format("%020d", ++tokens),
                    new TransactionTemplate(transactions), () -> now);
        }

        /** The job as so many earlier runs left it, due since the receipt. */
        private void attemptsBefore(int attempts, int limitHits) {
            jobs.put(new Job(PHOTO, PhotoFixtures.SALE, true, attempts, limitHits, RECEIVED, null, null, null, null));
        }

        private void source(byte[] bytes) {
            store.stored(Bucket.QUARANTINE, KEY, bytes, RECEIVED);
        }

        /** The lease ran out and another run has the job. */
        private void loseTheJob() {
            jobs.put(new Job(PHOTO, PhotoFixtures.SALE, true, 2, 0, now.plus(PhotoProcessingPolicy.LEASE), OTHER_TOKEN,
                    now, null, null));
        }

        private ListingPhoto photo() {
            return photos.stored(PHOTO).orElseThrow();
        }

        private Job job() {
            return jobs.job(PHOTO).orElseThrow();
        }
    }

    /** A commit after the named call gets no answer, although the database may have taken it. */
    private static final class UnclearTransactions extends NoDatabaseTransactions {

        private final List<String> calls;
        private String unclearAfter;

        private UnclearTransactions(List<String> calls) {
            this.calls = calls;
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            if (!calls.isEmpty() && calls.getLast().equals(unclearAfter)) {
                throw new TransactionSystemException("the connection broke at " + KEY);
            }
        }
    }
}
