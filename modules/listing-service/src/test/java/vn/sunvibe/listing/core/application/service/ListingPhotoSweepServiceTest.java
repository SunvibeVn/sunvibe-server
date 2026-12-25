package vn.sunvibe.listing.core.application.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.listing.core.application.shared.ListingPhotoClients;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings.ProcessorKind;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings.ScannerKind;
import vn.sunvibe.listing.core.application.shared.PhotoHealthProbes;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhotoVariant;
import vn.sunvibe.listing.core.domain.model.photo.PhotoIntakeHealth;
import vn.sunvibe.listing.core.domain.model.photo.PhotoJobErrorCode;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository.StoredVariant;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoJobRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoJobRepository.Job;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryMediaStore;
import vn.sunvibe.listing.core.testsupport.NoDatabaseTransactions;
import vn.sunvibe.listing.core.testsupport.PhotoFixtures;
import vn.sunvibe.listing.core.testsupport.ProbedIntake;
import vn.sunvibe.listing.core.testsupport.ScriptedNormalizer;
import vn.sunvibe.listing.core.testsupport.ScriptedScanner;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.StoreUnavailableException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The sweep of photos that never finished and of objects that no record names (listing-publish E06-S12 spec 5.8;
 * S12-AC-11, SV-387 item 3). The queries behind the fakes are proven on PostgreSQL in {@code ListingPhotoSweepPostgresTest}.
 */
class ListingPhotoSweepServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-10T08:00:00Z");
    private static final Duration A_SECOND = Duration.ofSeconds(1);
    /** The ages of the spec, written out: 50 minutes for a photo, 55 and 60 for an object. */
    private static final Instant FIFTY_MINUTES_AGO = NOW.minus(Duration.ofMinutes(50));
    private static final Instant OLD_SOURCE = NOW.minus(Duration.ofMinutes(55));
    private static final Instant OLD_COPY = NOW.minus(Duration.ofMinutes(60));

    private final Logger logger = (Logger) LoggerFactory.getLogger(ListingPhotoSweepService.class);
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

    /** At most 500 of them, the oldest first, each in a transaction of its own that is over when its source goes. */
    @Test
    void sweep_photoWaitingFiftyMinutes_jobClosedPhotoFailedSourceDeleted() {
        World world = new World(true);
        String inTime = world.received(1, FIFTY_MINUTES_AGO.plusMillis(1));
        String expired = world.received(2, FIFTY_MINUTES_AGO);

        world.service.sweep();

        assertExpired(world, expired);
        assertEquals(PhotoStatus.RECEIVED, world.photo(inTime).status());
        assertTrue(world.job(inTime).pending());
        assertEquals(List.of(key(inTime)), world.store.keys(Bucket.QUARANTINE));
        assertEquals(List.of("close", "store.delete QUARANTINE " + key(expired), "store.list QUARANTINE null 1000",
                "store.list MEDIA " + PhotoObjectKeys.firstIdOf(NOW.minus(Duration.ofHours(48))) + " 1000"), world.calls);

        World many = new World(true);
        List<String> oldestFirst = new ArrayList<>();
        for (int age = 501; age > 0; age--) {
            oldestFirst.add(many.received(age, FIFTY_MINUTES_AGO.minusMillis(age)));
        }

        many.service.sweep();

        assertEquals(oldestFirst.subList(0, 500).stream().map(id -> "store.delete QUARANTINE " + key(id)).toList(),
                many.calls.stream().filter(call -> call.startsWith("store.delete")).toList());
        assertEquals(500, many.transactions.begun);
        assertEquals(PhotoStatus.RECEIVED, many.photo(oldestFirst.getLast()).status());

        many.service.sweep();

        assertExpired(many, oldestFirst.getLast());
    }

    /** Switching the processing off leaves no source behind: the holder has a store and nothing else then. */
    @Test
    void sweep_processingOff_photoFailedSourceDeleted() {
        World world = new World(false);
        String expired = world.received(1, FIFTY_MINUTES_AGO);

        world.service.sweep();

        assertExpired(world, expired);
        assertEquals(List.of(), world.store.keys(Bucket.QUARANTINE));
    }

    /** A run ended the first photo after the sweep had listed it: its source is the run's to delete. */
    @Test
    void sweep_photoFinishedMeanwhile_sourceNotDeletedByStepOne() {
        World world = new World(true);
        String finished = world.received(1, FIFTY_MINUTES_AGO.minusSeconds(1));
        String expired = world.received(2, FIFTY_MINUTES_AGO);
        Instant finishedAt = NOW.minusMillis(5);
        world.photos.afterTheList = () -> {
            world.photos.finishFailed(finished, finishedAt);
            world.jobs.close(finished, PhotoJobErrorCode.ATTEMPTS_USED_UP, finishedAt);
        };

        world.service.sweep();

        assertEquals(finishedAt, world.photo(finished).finishedAtOrNull());
        assertEquals(PhotoJobErrorCode.ATTEMPTS_USED_UP, world.job(finished).codeOrNull());
        assertEquals(List.of(key(finished)), world.store.keys(Bucket.QUARANTINE));
        assertExpired(world, expired);
    }

    @Test
    void sweep_oldSourceObjects_onlyUnnamedDeleted() {
        World world = new World(true);
        // received only just, after an upload that took its time
        String waiting = world.received(1, NOW.minusSeconds(60));
        String uploading = world.uploading(2, NOW.plusSeconds(60));
        String stopped = world.uploading(3, NOW.minusSeconds(60));
        String finished = world.received(4, NOW.minusSeconds(60));
        world.photos.finishFailed(finished, NOW.minusSeconds(30));
        List<String> named = List.of(key(waiting), key(uploading));
        named.forEach(world::oldSource);
        List.of(PhotoObjectKeys.source(waiting, id(90)), PhotoObjectKeys.source(uploading, id(90)), key(stopped),
                key(finished), key(id(5))).forEach(world::oldSource);

        world.service.sweep();

        assertEquals(named, world.store.keys(Bucket.QUARANTINE));
    }

    @Test
    void sweep_oldMediaObjects_onlyUnnamedDeleted() {
        World world = new World(true);
        String ready = world.received(1, NOW.minusSeconds(60));
        world.photos.finishReady(ready, NOW.minusSeconds(30),
                List.of(copy(VariantKind.FULL, 2), copy(VariantKind.THUMBNAIL, 2)));
        List<String> named = List.of(PhotoObjectKeys.variant(ready, 2, VariantKind.FULL),
                PhotoObjectKeys.variant(ready, 2, VariantKind.THUMBNAIL));
        named.forEach(world::oldCopy);
        List.of(PhotoObjectKeys.variant(ready, 1, VariantKind.FULL),
                PhotoObjectKeys.variant(ready, 2, VariantKind.PREVIEW),
                PhotoObjectKeys.variant(id(2), 2, VariantKind.FULL)).forEach(world::oldCopy);

        world.service.sweep();

        assertEquals(named, world.store.keys(Bucket.MEDIA));
    }

    /** A run or an upload that still goes on may have written them. */
    @Test
    void sweep_youngObjects_stay() {
        World world = new World(true);
        String youngSource = PhotoObjectKeys.source(id(1), id(91));
        String youngCopy = PhotoObjectKeys.variant(id(1), 1, VariantKind.FULL);
        world.store.stored(Bucket.QUARANTINE, youngSource, new byte[] {1}, OLD_SOURCE.plus(A_SECOND));
        world.store.stored(Bucket.MEDIA, youngCopy, new byte[] {1}, OLD_COPY.plus(A_SECOND));
        world.oldSource(PhotoObjectKeys.source(id(2), id(92)));
        world.oldCopy(PhotoObjectKeys.variant(id(2), 1, VariantKind.FULL));

        world.service.sweep();

        assertEquals(List.of(youngSource), world.store.keys(Bucket.QUARANTINE));
        assertEquals(List.of(youngCopy), world.store.keys(Bucket.MEDIA));
    }

    /** Whoever wrote them, the listing's photos did not: the store's probes, survey's keys, a key in the wrong bucket. */
    @Test
    void sweep_foreignKeys_leftAlone() {
        World world = new World(true);
        List<String> notSources = List.of(PhotoObjectKeys.variant(id(1), 1, VariantKind.FULL),
                "quarantine/" + id(2) + "/1", "quarantine/health/" + id(3));
        List<String> notCopies = List.of(PhotoObjectKeys.source(id(1), id(91)), "health/" + id(3),
                "media/" + id(2) + "/1/FULL");
        notSources.forEach(world::oldSource);
        notCopies.forEach(world::oldCopy);
        world.oldSource(PhotoObjectKeys.source(id(4), id(94)));
        world.oldCopy(PhotoObjectKeys.variant(id(4), 1, VariantKind.FULL));

        world.service.sweep();

        assertEquals(notSources, world.store.keys(Bucket.QUARANTINE));
        assertEquals(notCopies, world.store.keys(Bucket.MEDIA));
    }

    /** A photo's id starts with the time it was made, so the media step never walks the whole bucket. */
    @Test
    void sweep_mediaStep_startsAtFortyEightHours() {
        World world = new World(true);
        Instant windowStart = NOW.minus(Duration.ofHours(48));
        String before = PhotoObjectKeys.variant(PhotoObjectKeys.firstIdOf(windowStart.minusMillis(1)), 1,
                VariantKind.FULL);
        world.oldCopy(before);
        world.oldCopy(PhotoObjectKeys.variant(PhotoObjectKeys.firstIdOf(windowStart), 1, VariantKind.FULL));

        world.service.sweep();

        assertEquals(List.of(before), world.store.keys(Bucket.MEDIA));
        assertTrue(world.calls.contains("store.list MEDIA " + PhotoObjectKeys.firstIdOf(windowStart) + " 1000"),
                world.calls.toString());
    }

    /** Ten pages a run; the end of the bucket sends the next run back to the beginning. */
    @Test
    void sweep_moreThanTenPages_goesOnWhereItStopped() {
        World world = new World(true);
        for (int number = 1; number <= 10_000; number++) {
            world.store.stored(Bucket.QUARANTINE, PhotoObjectKeys.source(id(number), id(1)), new byte[] {1}, NOW);
            world.store.stored(Bucket.MEDIA, PhotoObjectKeys.variant(id(number), 1, VariantKind.FULL), new byte[] {1},
                    NOW);
        }
        String lastSource = PhotoObjectKeys.source(id(10_001), id(1));
        String lastCopy = PhotoObjectKeys.variant(id(10_001), 1, VariantKind.FULL);
        world.oldSource(lastSource);
        world.oldCopy(lastCopy);
        String windowStart = PhotoObjectKeys.firstIdOf(NOW.minus(Duration.ofHours(48)));

        world.service.sweep();
        List<String> firstRun = world.listsAndClear();
        assertEquals(20, firstRun.size());
        assertEquals("store.list QUARANTINE null 1000", firstRun.getFirst());
        assertEquals("store.list MEDIA " + windowStart + " 1000", firstRun.get(10));
        assertTrue(world.store.keys(Bucket.QUARANTINE).contains(lastSource));
        assertTrue(world.store.keys(Bucket.MEDIA).contains(lastCopy));

        world.service.sweep();
        assertEquals(List.of("store.list QUARANTINE " + PhotoObjectKeys.source(id(10_000), id(1)) + " 1000",
                        "store.list MEDIA " + PhotoObjectKeys.variant(id(10_000), 1, VariantKind.FULL) + " 1000"),
                world.listsAndClear());
        assertFalse(world.store.keys(Bucket.QUARANTINE).contains(lastSource));
        assertFalse(world.store.keys(Bucket.MEDIA).contains(lastCopy));

        world.service.sweep();
        assertEquals(firstRun, world.listsAndClear());

        // the window has moved past the place where the media step stopped
        world.now = NOW.plus(Duration.ofHours(49));
        world.service.sweep();
        assertTrue(world.calls.contains(
                "store.list MEDIA " + PhotoObjectKeys.firstIdOf(NOW.plus(Duration.ofHours(1))) + " 1000"));
    }

    @Test
    void sweep_oneStepFails_otherTwoRun() {
        List<Consumer<World>> failures = List.of(
                world -> world.photos.afterTheList = () -> {
                    throw new IllegalStateException("the database is away");
                },
                world -> world.store.onCall = failingAt("store.list QUARANTINE"),
                world -> world.store.onCall = failingAt("store.list MEDIA"));

        for (int failing = 0; failing < failures.size(); failing++) {
            log.list.clear();
            World world = new World(false);
            String expired = world.received(1, FIFTY_MINUTES_AGO);
            String orphan = PhotoObjectKeys.source(id(2), id(92));
            String copy = PhotoObjectKeys.variant(id(2), 1, VariantKind.FULL);
            world.oldSource(orphan);
            world.oldCopy(copy);
            failures.get(failing).accept(world);

            world.service.sweep();

            String step = "step " + (failing + 1) + " failed";
            assertEquals(failing != 0, world.photo(expired).status() == PhotoStatus.FAILED, step);
            assertEquals(failing != 1, !world.store.keys(Bucket.QUARANTINE).contains(orphan), step);
            assertEquals(failing != 2, !world.store.keys(Bucket.MEDIA).contains(copy), step);
            assertEquals(1, linesAt(Level.ERROR).size(), step);
        }
    }

    /** An object the store does not delete keeps neither the other objects nor the photos that wait behind it. */
    @Test
    void sweep_deleteFails_restGoesOn() {
        World world = new World(false);
        String first = world.received(1, FIFTY_MINUTES_AGO.minusSeconds(1));
        String second = world.received(2, FIFTY_MINUTES_AGO);
        String stuck = PhotoObjectKeys.source(id(3), id(93));
        world.oldSource(stuck);
        world.oldSource(PhotoObjectKeys.source(id(4), id(94)));
        world.store.onCall = failingAt("store.delete QUARANTINE " + key(first))
                .andThen(failingAt("store.delete QUARANTINE " + stuck));

        world.service.sweep();

        assertEquals(PhotoStatus.FAILED, world.photo(first).status());
        assertExpired(world, second);
        assertEquals(List.of(key(first), stuck), world.store.keys(Bucket.QUARANTINE));
    }

    @Test
    void sweep_logs_countsOnlyAndErrorWhenProcessingIsOn() {
        new World(true).service.sweep();
        assertEquals(List.of(), log.list);

        for (boolean processingOn : new boolean[] {true, false}) {
            log.list.clear();
            World world = new World(processingOn);
            world.received(1, FIFTY_MINUTES_AGO.minusSeconds(1));
            world.received(2, FIFTY_MINUTES_AGO);
            for (int number = 3; number <= 5; number++) {
                world.oldSource(PhotoObjectKeys.source(id(number), id(90)));
            }
            for (int number = 3; number <= 6; number++) {
                world.oldCopy(PhotoObjectKeys.variant(id(number), 1, VariantKind.FULL));
            }
            world.store.onCall = failingAt("store.delete MEDIA " + id(6));

            world.service.sweep();

            assertEquals(List.of("The sweep of the listing photos ended 2 that never finished, deleted 3 sources and 3"
                    + " copies that nothing names, and could not delete 1 objects"), linesAt(Level.INFO));
            assertEquals(processingOn
                    ? List.of("2 listing photos waited 50 minutes for their processing, which is on; they failed")
                    : List.of(), linesAt(Level.ERROR));
            assertEquals(processingOn ? 2 : 1, log.list.size());
        }
    }

    /** E06-S13 spec 5.5: the failures so far, the three steps as before, the probes, the close of the sweep. */
    @Test
    void sweep_order_countStepsProbesClose() {
        World world = new World(true, true);
        String expired = world.received(1, FIFTY_MINUTES_AGO);

        world.service.sweep();

        String inTransaction = InMemoryMediaStore.IN_TRANSACTION;
        assertEquals(List.of("health.read" + inTransaction, "close", "store.delete QUARANTINE " + key(expired),
                "store.list QUARANTINE null 1000",
                "store.list MEDIA " + PhotoObjectKeys.firstIdOf(NOW.minus(Duration.ofHours(48))) + " 1000",
                "store.probe QUARANTINE", "store.probe MEDIA", "health.recordProbePassed" + inTransaction,
                "scanner.probe", "health.recordProbePassed" + inTransaction,
                "processor.probe", "health.recordProbePassed" + inTransaction,
                "existsDue", "readCounts.purgeBefore 2026-11-10T06:00:00Z" + inTransaction,
                "health.finishSweep" + inTransaction), world.calls);
        assertEquals(NOW, world.health().lastSweepOkAtOrNull());
        assertNull(world.health().intakePausedSinceOrNull());
    }

    /** ADR-011 decision 5: no source stays an hour. The step sees the whole quarantine, so the pause ends with the object. */
    @Test
    void sweep_overdueSource_pausedUntilItIsGone() {
        World world = new World(true);
        String stuck = PhotoObjectKeys.source(id(1), id(91));
        world.store.stored(Bucket.QUARANTINE, stuck, new byte[] {1}, NOW.minus(Duration.ofMinutes(60)));
        world.store.onCall = failingAt("store.delete QUARANTINE");

        world.now = NOW.minusMillis(1);
        world.service.sweep();
        assertNull(world.health().pauseReasonOrNull(), "not an hour old yet");

        world.now = NOW;
        world.service.sweep();
        assertPaused(world, PhotoPauseReason.DELETION_OVERDUE, NOW);

        world.now = NOW.plus(Duration.ofHours(72));
        world.service.sweep();
        assertPaused(world, PhotoPauseReason.DELETION_OVERDUE, NOW);

        world.store.onCall = call -> { };
        world.service.sweep();
        assertEquals(List.of(), world.store.keys(Bucket.QUARANTINE));
        assertNull(world.health().pauseReasonOrNull());
    }

    /** The photo ends in this very sweep, whose first step cannot delete the source either: it is one object, not two. */
    @Test
    void sweep_overdueSourceOfExpiredPhoto_countedOnce() {
        World world = new World(true);
        String expired = world.received(1, NOW.minus(Duration.ofMinutes(60)));
        world.oldSource(PhotoObjectKeys.source(id(2), id(92)));
        world.store.onCall = failingAt("store.delete QUARANTINE");
        Logger probesLogger = (Logger) LoggerFactory.getLogger(PhotoHealthProbes.class);
        probesLogger.addAppender(log);
        try {
            world.service.sweep();
        } finally {
            probesLogger.detachAppender(log);
        }

        assertEquals(PhotoStatus.FAILED, world.photo(expired).status());
        assertEquals(1, linesAt(Level.ERROR).stream()
                .filter(line -> line.contains("1 sources and 0 copies could not be deleted in time")).count(),
                linesAt(Level.ERROR).toString());
    }

    /**
     * ADR-011 decision 5: a day for a copy that no row names. The media step looks 48 hours back, so from then on the copy
     * holds nothing up, although it may still be there (spec 5.5, N-6).
     */
    @Test
    void sweep_overdueCopy_pausedThenOpenAfterFortyEightHours() {
        World world = new World(true);
        String stuck = PhotoObjectKeys.variant(PhotoObjectKeys.firstIdOf(NOW), 1, VariantKind.FULL);
        world.copy(stuck, NOW);
        world.store.onCall = failingAt("store.delete MEDIA");
        Instant aDayOld = NOW.plus(Duration.ofHours(24));

        world.now = aDayOld.minusMillis(1);
        world.service.sweep();
        assertNull(world.health().pauseReasonOrNull(), "not a day old yet");

        world.now = aDayOld;
        world.service.sweep();
        assertPaused(world, PhotoPauseReason.DELETION_OVERDUE, aDayOld);

        world.now = NOW.plus(Duration.ofHours(48));
        world.service.sweep();
        assertPaused(world, PhotoPauseReason.DELETION_OVERDUE, aDayOld);

        world.now = NOW.plus(Duration.ofHours(48)).plusMillis(1);
        world.service.sweep();
        assertNull(world.health().pauseReasonOrNull());
        assertEquals(List.of(stuck), world.store.keys(Bucket.MEDIA));
    }

    /** A step takes ten pages a sweep: a later part of the bucket that is clean does not end the pause of an earlier one. */
    @Test
    void sweep_overdueInEarlierPartOfRound_stillCounts() {
        for (Bucket bucket : Bucket.values()) {
            World world = new World(true);
            String earlier = PhotoObjectKeys.firstIdOf(NOW.minus(Duration.ofHours(30)));
            String stuck = bucket == Bucket.QUARANTINE ? PhotoObjectKeys.source(earlier, id(91))
                    : PhotoObjectKeys.variant(earlier, 1, VariantKind.FULL);
            if (bucket == Bucket.MEDIA) {
                world.failed(earlier);
            }
            world.store.stored(bucket, stuck, new byte[] {1}, NOW.minus(Duration.ofHours(30)));
            for (int number = 1; number <= 10_000; number++) {
                world.store.stored(bucket, bucket == Bucket.QUARANTINE ? PhotoObjectKeys.source(id(number), id(1))
                        : PhotoObjectKeys.variant(id(number), 1, VariantKind.FULL), new byte[] {1}, NOW);
            }
            world.store.onCall = failingAt("store.delete " + bucket);

            world.service.sweep();
            assertPaused(world, PhotoPauseReason.DELETION_OVERDUE, NOW);
            world.service.sweep();
            assertPaused(world, PhotoPauseReason.DELETION_OVERDUE, NOW);

            // the next round deletes it in its first part, and is over with its second
            world.store.onCall = call -> { };
            world.service.sweep();
            assertFalse(world.store.keys(bucket).contains(stuck));
            assertPaused(world, PhotoPauseReason.DELETION_OVERDUE, NOW);
            world.service.sweep();
            assertNull(world.health().pauseReasonOrNull(), bucket.name());
        }
    }

    /** Without a whole sweep the time of the last one stays, so the intake closes by itself when that is too long ago. */
    @Test
    void sweep_stepBrokeOff_sweepTimeKept() {
        List<Consumer<World>> failures = List.of(
                world -> world.photos.afterTheList = () -> {
                    throw new IllegalStateException("the database is away");
                },
                world -> world.store.onCall = failingAt("store.list QUARANTINE"),
                world -> world.store.onCall = failingAt("store.list MEDIA"));
        Instant lastWhole = NOW.minus(Duration.ofMinutes(5));

        for (Consumer<World> failure : failures) {
            World world = new World(true);
            world.probed.health.put(new PhotoIntakeHealth(4, null, lastWhole, null, null, lastWhole,
                    PhotoPauseReason.SCANNER));
            failure.accept(world);

            world.service.sweep();
            assertEquals(lastWhole, world.health().lastSweepOkAtOrNull());
            assertPaused(world, PhotoPauseReason.SCANNER, lastWhole);
            assertEquals(4, world.probed.probedAndClear().size(), "the probes run all the same");

            world.photos.afterTheList = () -> { };
            world.store.onCall = call -> { };
            world.service.sweep();
            assertEquals(NOW, world.health().lastSweepOkAtOrNull());
            assertNull(world.health().pauseReasonOrNull());
        }
    }

    /** No scanner and no processor are there to ask, and a photo that came in would wait for nobody. */
    @Test
    void sweep_processingOff_storeOnlyNeverOpens() {
        World world = new World(false);

        for (Instant at : List.of(NOW, NOW.plusSeconds(300), NOW.plusSeconds(600))) {
            world.now = at;
            world.service.sweep();

            assertEquals(List.of("store.probe QUARANTINE", "store.probe MEDIA"), world.probed.probedAndClear());
            assertPaused(world, PhotoPauseReason.PROCESSING_OFF, NOW);
            assertEquals(at, world.health().lastSweepOkAtOrNull());
        }
    }

    @Test
    void sweep_healthRowAway_threeStepsStillRun() {
        World world = new World(true);
        String expired = world.received(1, FIFTY_MINUTES_AGO);
        world.oldSource(PhotoObjectKeys.source(id(2), id(92)));
        world.oldCopy(PhotoObjectKeys.variant(id(2), 1, VariantKind.FULL));
        world.probed.health.onCall = call -> {
            throw new IllegalStateException("the row is away");
        };

        world.service.sweep();

        assertExpired(world, expired);
        assertEquals(List.of(), world.store.keys(Bucket.QUARANTINE));
        assertEquals(List.of(), world.store.keys(Bucket.MEDIA));
    }

    /** ADR-011: a client may take its time, and no database connection waits for it. */
    @Test
    void sweep_probes_noTransactionOpen() {
        World world = new World(true);
        world.received(1, FIFTY_MINUTES_AGO);

        world.service.sweep();

        assertEquals(List.of("store.probe QUARANTINE", "store.probe MEDIA", "scanner.probe", "processor.probe"),
                world.probed.probedAndClear());
    }

    private static void assertPaused(World world, PhotoPauseReason reason, Instant since) {
        assertEquals(reason, world.health().pauseReasonOrNull());
        assertEquals(since, world.health().intakePausedSinceOrNull());
    }

    private static void assertExpired(World world, String photoId) {
        assertEquals(PhotoStatus.FAILED, world.photo(photoId).status());
        assertEquals(NOW, world.photo(photoId).finishedAtOrNull());
        assertFalse(world.job(photoId).pending());
        assertEquals(PhotoJobErrorCode.SOURCE_EXPIRED, world.job(photoId).codeOrNull());
        assertFalse(world.store.keys(Bucket.QUARANTINE).contains(key(photoId)));
    }

    private List<String> linesAt(Level level) {
        return log.list.stream().filter(event -> event.getLevel() == level).map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    private static Consumer<String> failingAt(String prefix) {
        return started -> {
            if (started.startsWith(prefix)) {
                throw new StoreUnavailableException(StoreUnavailableException.CONNECTION);
            }
        };
    }

    /** An id in the form of the generator, of the hour before the sweep; they sort by their number. */
    private static String id(int number) {
        return PhotoObjectKeys.firstIdOf(NOW.minus(Duration.ofHours(1))).substring(0, 10)
                + String.format("%016d", number);
    }

    /** The source of the photo, written under its own upload. */
    private static String key(String photoId) {
        return PhotoObjectKeys.source(photoId, tokenOf(photoId));
    }

    private static String tokenOf(String photoId) {
        return photoId.substring(0, 25) + "Z";
    }

    private static ListingPhotoVariant copy(VariantKind kind, int attempt) {
        return new ListingPhotoVariant(kind, attempt, "b".repeat(64), 1L, 400, 300, "test-12", NOW);
    }

    /** The photos, jobs and buckets one sweep meets. */
    private static final class World {

        private final List<String> calls = new ArrayList<>();
        private final SweptPhotos photos = new SweptPhotos();
        private final InMemoryListingPhotoJobRepository jobs = new InMemoryListingPhotoJobRepository(calls);
        private final InMemoryMediaStore store = new InMemoryMediaStore(calls);
        private final NoDatabaseTransactions transactions = new NoDatabaseTransactions();
        /** The probes' clients, repositories and transactions are none of the fields above. */
        private final ProbedIntake probed;
        private Instant now = NOW;
        private int failed;
        private final ListingPhotoSweepService service;

        private World(boolean processingOn) {
            this(processingOn, false);
        }

        /** With one list, what the probes ask and write stands between the calls of the sweep. */
        private World(boolean processingOn, boolean oneList) {
            probed = new ProbedIntake(processingOn, oneList ? calls : new ArrayList<>());
            ListingPhotoClients clients = new ListingPhotoClients(store,
                    processingOn ? new ScriptedScanner(calls) : null, processingOn ? new ScriptedNormalizer(calls) : null);
            ListingPhotoProcessingSettings settings = new ListingPhotoProcessingSettings(processingOn, ScannerKind.NONE,
                    null, 3310, Duration.ofSeconds(30), ProcessorKind.NONE, null, 7300, null, Duration.ofSeconds(5),
                    Duration.ofMinutes(2), Duration.ofMinutes(5));
            service = new ListingPhotoSweepService(photos, jobs, clients, settings, probed.probes,
                    new TransactionTemplate(transactions),
                    new ListingPhotoOrphanGuard(photos, "", NOW), () -> now);
        }

        private PhotoIntakeHealth health() {
            return probed.health.row();
        }

        /** A received photo with its waiting job and its source, all of that time. */
        private String received(int number, Instant receivedAt) {
            String photoId = id(number);
            put(number, PhotoStatus.RECEIVED, null, null, receivedAt, key(photoId));
            jobs.put(new Job(photoId, PhotoFixtures.SALE, true, 0, 0, receivedAt, null, null, null, null));
            store.stored(Bucket.QUARANTINE, key(photoId), new byte[] {1}, receivedAt);
            return photoId;
        }

        /** A photo whose bytes one upload brings, or brought, until that time. */
        private String uploading(int number, Instant until) {
            put(number, PhotoStatus.AWAITING_CONTENT, tokenOf(id(number)), until, null, null);
            return id(number);
        }

        private void put(int number, PhotoStatus status, String claimToken, Instant claimedUntil, Instant receivedAt,
                         String quarantineKey) {
            Instant createdAt = NOW.minus(Duration.ofHours(2));
            ListingPhoto photo = ListingPhoto.load(id(number), PhotoFixtures.LISTING, PhotoFixtures.SALE,
                    PhotoFixtures.uploadKey(number), PhotoFixtures.SALE, PhotoFixtures.CAPTURED_ON, SpaceLabel.BEDROOM,
                    null, true, true, true, PhotoFixtures.SIZE, PhotoFixtures.SHA256, status, createdAt,
                    createdAt.plus(ListingPhoto.UPLOAD_WINDOW), claimToken, claimedUntil, receivedAt, quarantineKey, null,
                    null);
            photos.put(photo, PhotoFixtures.member(photo));
        }

        private void oldSource(String key) {
            store.stored(Bucket.QUARANTINE, key, new byte[] {1}, OLD_SOURCE);
        }

        /** A copy that a photo left over: without a photo of its own yet, one whose checking failed (SV-396). */
        private void oldCopy(String key) {
            copy(key, OLD_COPY);
        }

        private void copy(String key, Instant writtenAt) {
            PhotoObjectKeys.variantOf(key).map(StoredVariant::photoId)
                    .filter(photoId -> photos.stored(photoId).isEmpty()).ifPresent(this::failed);
            store.stored(Bucket.MEDIA, key, new byte[] {1}, writtenAt);
        }

        private void failed(String photoId) {
            Instant createdAt = NOW.minus(Duration.ofHours(14));
            ListingPhoto photo = ListingPhoto.load(photoId, PhotoFixtures.LISTING, PhotoFixtures.SALE,
                    PhotoFixtures.uploadKey(++failed), PhotoFixtures.SALE, PhotoFixtures.CAPTURED_ON, SpaceLabel.BEDROOM,
                    null, true, true, true, PhotoFixtures.SIZE, PhotoFixtures.SHA256, PhotoStatus.FAILED, createdAt,
                    createdAt.plus(ListingPhoto.UPLOAD_WINDOW), null, null, createdAt, key(photoId), null, createdAt);
            photos.put(photo, PhotoFixtures.member(photo));
        }

        /** The pages asked for since the last look. */
        private List<String> listsAndClear() {
            List<String> lists = calls.stream().filter(call -> call.startsWith("store.list")).toList();
            calls.clear();
            return lists;
        }

        private ListingPhoto photo(String photoId) {
            return photos.stored(photoId).orElseThrow();
        }

        private Job job(String photoId) {
            return jobs.job(photoId).orElseThrow();
        }
    }

    /** Lets a test act between the list of the expired photos and the first of their transactions. */
    private static final class SweptPhotos extends InMemoryListingPhotoRepository {

        private Runnable afterTheList = () -> { };

        @Override
        public List<ReceivedSource> findReceivedBefore(Instant before, int limit) {
            List<ReceivedSource> found = super.findReceivedBefore(before, limit);
            afterTheList.run();
            return found;
        }
    }
}
