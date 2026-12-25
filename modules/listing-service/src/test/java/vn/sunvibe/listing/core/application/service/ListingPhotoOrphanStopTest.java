package vn.sunvibe.listing.core.application.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.listing.core.application.shared.ListingPhotoClients;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings.ProcessorKind;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings.ScannerKind;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoJobRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryMediaStore;
import vn.sunvibe.listing.core.testsupport.NoDatabaseTransactions;
import vn.sunvibe.listing.core.testsupport.ProbedIntake;
import vn.sunvibe.listing.core.testsupport.ScriptedNormalizer;
import vn.sunvibe.listing.core.testsupport.ScriptedScanner;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SV-396: the sweep deletes a copy that nothing names only when the row of its photo proves it a left-over. Every other one
 * it holds, as behind an empty or wrongly restored database, and it pauses the photo intake. The rule's query is proven
 * on PostgreSQL in {@code ListingPhotoSweepPostgresTest}.
 */
class ListingPhotoOrphanStopTest {

    private static final Instant NOW = Instant.parse("2026-11-10T08:00:00Z");
    private static final Duration RECENT = Duration.ofHours(3);

    private final List<Logger> loggers = List.of((Logger) LoggerFactory.getLogger(ListingPhotoOrphanGuard.class),
            (Logger) LoggerFactory.getLogger(ListingPhotoSweepService.class));
    private final ListAppender<ILoggingEvent> log = new ListAppender<>();
    private final List<String> calls = new ArrayList<>();
    private final RowsOfPhotos photos = new RowsOfPhotos();
    private final InMemoryMediaStore store = new InMemoryMediaStore(calls);
    private final ProbedIntake probed = new ProbedIntake(true);
    private Instant now = NOW;
    private final ListingPhotoSweepService service = service("");
    private int made;

    @BeforeEach
    void captureLog() {
        log.start();
        loggers.forEach(logger -> logger.addAppender(log));
    }

    @AfterEach
    void releaseLog() {
        loggers.forEach(logger -> logger.detachAppender(log));
    }

    @Test
    void sweep_emptyDatabase_noCopyGoes_intakePaused() {
        List<String> copies = photos(7, RECENT, null);

        service.sweep();

        assertStored(copies);
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull());
        assertEquals(List.of("ERROR The sweep of the listing photos keeps 21 copies whose photo the database does not know"
                + " as checked (an empty or wrongly restored database?)"), logged());
    }

    /** One photo is enough: no share of the copies and no number of them is needed. */
    @Test
    void sweep_oneUnknownPhotoAmongMany_staysAndPauses_noOtherGoesUntilItIsKnown() {
        List<String> named = photos(100, Duration.ofHours(5), PhotoStatus.READY);
        List<String> earlierAttempt = named.subList(0, 3).stream().map(key -> key.replace("/1/", "/2/")).toList();
        earlierAttempt.forEach(key -> store.stored(Bucket.MEDIA, key, new byte[] {1}, NOW.minus(RECENT)));
        List<String> failed = photos(2, RECENT, PhotoStatus.FAILED);
        List<String> rejected = photos(2, RECENT, PhotoStatus.REJECTED);
        List<String> unknown = photos(1, RECENT, null);

        service.sweep();

        assertStored(named);
        for (List<String> copies : List.of(unknown, earlierAttempt, failed, rejected)) {
            assertStored(copies);
        }
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull());

        now = NOW.plus(Duration.ofDays(3));
        photos.know(unknown, PhotoStatus.READY);
        service.sweep();
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull(), "the left-overs are still there");
        service.sweep();
        assertNull(pauseReasonOrNull());
        assertStored(unknown);
        for (List<String> leftOvers : List.of(earlierAttempt, failed, rejected)) {
            assertGone(leftOvers);
        }
    }

    /** Behind an older backup the sweep itself ends a photo as failed: its copies may be good for another half a day. */
    @Test
    void sweep_photoFailedJustNow_copiesWaitTwelveHours_intakeOpen() {
        List<String> copies = photos(1, RECENT, PhotoStatus.FAILED);
        photos.failedAtOrNull = NOW;
        now = NOW.plus(Duration.ofHours(12)).minusMillis(1);
        service.sweep();
        assertStored(copies);
        assertNull(pauseReasonOrNull());

        now = NOW.plus(Duration.ofHours(12));
        service.sweep();
        assertGone(copies);
    }

    /** What was held is known only in memory, so a new instance deletes nothing before it has been through the bucket. */
    @Test
    void sweep_afterARestart_leftOverOnAnEarlierPageThanTheHeldCopy_stays() {
        List<String> failed = photos(1, Duration.ofHours(5), PhotoStatus.FAILED);
        photos.failedAtOrNull = NOW;
        photos(400, Duration.ofHours(4), PhotoStatus.READY);
        List<String> unknown = photos(1, RECENT, null);
        service.sweep();
        now = NOW.plus(Duration.ofHours(13));

        ListingPhotoSweepService restarted = service("");
        for (int sweep = 1; sweep <= 3; sweep++) {
            restarted.sweep();
            assertStored(failed);
            assertStored(unknown);
        }
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull());
    }

    /** The pause is written at the end of the sweep that found its reason, so a copy may leave the 48 hours in between. */
    @Test
    void sweep_copyAtTheEdgeOfTheWindow_pauseStays() {
        List<String> edge = photos(1, Duration.ofHours(48).minusSeconds(30), null);
        photos.beforeRead = read -> now = NOW.plus(Duration.ofMinutes(1));
        service.sweep();
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull());

        service.sweep();
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull());
        assertStored(edge);
    }

    /** Another instance paused the intake: a clean round that this one ended before says nothing about that. */
    @Test
    void sweep_pausedByAnotherInstance_onlyALaterWholeRoundCounts() {
        photos(3_400, Duration.ofHours(40), PhotoStatus.READY);
        service.sweep();
        service.sweep();
        assertNull(pauseReasonOrNull());
        List<String> lost = photos(1, RECENT, null);
        ListingPhotoSweepService other = service("");
        now = NOW.plus(Duration.ofMinutes(5));
        other.sweep();
        other.sweep();
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull());

        for (int sweep = 1; sweep <= 3; sweep++) {
            service.sweep();
            assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull(), "sweep " + sweep);
        }
        assertStored(lost);
    }

    /** The same gap in the middle of a round: what the short window skipped is looked at again. */
    @Test
    void sweep_pauseRowGivesNoAnswerWithinARound_theRoundBeginsAnew() {
        photos(3_400, Duration.ofHours(46), PhotoStatus.READY);
        List<String> lost = photos(1, Duration.ofHours(45), null);
        photos(3_400, Duration.ofHours(30), PhotoStatus.READY);
        for (int sweep = 1; sweep <= 4; sweep++) {
            service.sweep();
        }
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull());
        now = NOW.plus(Duration.ofHours(10));
        probed.health.onCall = call -> {
            throw new IllegalStateException("the row is away");
        };
        service.sweep();
        probed.health.onCall = call -> { };

        for (int sweep = 1; sweep <= 4; sweep++) {
            service.sweep();
            assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull(), "sweep " + sweep);
        }
        assertStored(lost);
    }

    /** However many they are: broken runs do not close the intake. */
    @Test
    void sweep_onlyProvenLeftOvers_allGo_intakeOpen() {
        List<String> leftOvers = photos(50, RECENT, PhotoStatus.FAILED);

        service.sweep();

        assertGone(leftOvers);
        assertNull(pauseReasonOrNull());
        assertEquals(List.of("INFO"), logged().stream().map(line -> line.substring(0, 4)).toList());
    }

    /** A database restored to the time before the check ended: it still waits for the photo whose copies are stored. */
    @ParameterizedTest
    @EnumSource(names = {"AWAITING_CONTENT", "RECEIVED"})
    void sweep_photoNotCheckedYet_staysAndPauses(PhotoStatus status) {
        List<String> copies = photos(1, RECENT, status);

        service.sweep();

        assertStored(copies);
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull());
    }

    /** The rows of the copies alone are lost: a photo that is ready has copies. */
    @Test
    void sweep_readyPhotoWithoutRecordedCopies_staysAndPauses() {
        List<String> copies = photos(1, RECENT, PhotoStatus.READY);
        photos.recorded.clear();

        service.sweep();

        assertStored(copies);
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull());
    }

    /** ADR-011 decision 5: no source stays an hour. None that old is used any more, whatever the rows say. */
    @Test
    void sweep_emptyDatabase_oldSourcesStillGo() {
        photos(7, RECENT, null);
        for (int number = 0; number < 25; number++) {
            store.stored(Bucket.QUARANTINE, PhotoObjectKeys.source(id(Duration.ofHours(1)), id(Duration.ofHours(1))),
                    new byte[] {1}, NOW.minus(Duration.ofMinutes(55)));
        }

        service.sweep();

        assertEquals(List.of(), store.keys(Bucket.QUARANTINE));
    }

    /** Restored to an earlier hour, and nobody acts for five days: each sweep keeps the copies, the pause and its line. */
    @Test
    void sweep_restoredToAnEarlierHour_timePasses_copiesStay_intakeStaysPaused() {
        for (int hoursAgo = 47; hoursAgo >= 4; hoursAgo--) {
            photos(10, Duration.ofHours(hoursAgo), PhotoStatus.READY);
        }
        List<String> lost = photos(110, RECENT, null);

        for (int hour = 0; hour <= 120; hour++) {
            now = NOW.plus(Duration.ofHours(hour));
            log.list.clear();
            service.sweep();
            assertStored(lost);
            assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull(), "after " + hour + " hours");
            assertTrue(logged().stream().anyMatch(line -> line.startsWith("ERROR") && line.contains(" 330 copies")),
                    "after " + hour + " hours: " + logged());
        }
    }

    /** The same for an instance that starts while the pause runs: the pause is in the database. */
    @Test
    void sweep_afterARestart_threeDaysLater_theHeldCopiesAreStillSeen() {
        List<String> lost = photos(1, RECENT, null);
        service.sweep();
        now = NOW.plus(Duration.ofDays(3));

        service("").sweep();

        assertStored(lost);
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull());
    }

    @Test
    void sweep_databaseCorrectedAfterDays_nextSweepOpensTheIntake() {
        List<String> copies = photos(7, RECENT, null);
        service.sweep();
        now = NOW.plus(Duration.ofDays(3));
        service.sweep();
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull());
        photos.know(copies, PhotoStatus.READY);

        service.sweep();

        assertStored(copies);
        assertNull(pauseReasonOrNull());
    }

    /** One sweep takes ten pages of the bucket; what it held in the first ones holds the pause until a round is clean. */
    @Test
    void sweep_heldInAnEarlierPartOfTheRound_pauseLastsUntilACleanRound() {
        List<String> first = photos(1, Duration.ofHours(45), null);
        photos(3_400, Duration.ofHours(40), PhotoStatus.READY);
        List<String> last = photos(1, RECENT, null);

        for (int sweep = 1; sweep <= 4; sweep++) {
            service.sweep();
            assertStored(first);
            assertStored(last);
            assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull(), "sweep " + sweep);
        }

        photos.know(first, PhotoStatus.READY);
        photos.know(last, PhotoStatus.READY);
        service.sweep();
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull(), "the round is not over");
        service.sweep();
        assertNull(pauseReasonOrNull());
        assertStored(first);
        assertStored(last);
    }

    /** A new instance has seen no whole round yet, so its first ten pages say nothing about those behind them. */
    @Test
    void sweep_afterARestart_heldBehindTheFirstTenPages_pauseStays() {
        photos(3_400, Duration.ofHours(40), PhotoStatus.READY);
        List<String> last = photos(1, RECENT, null);
        service.sweep();
        service.sweep();
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull());

        ListingPhotoSweepService restarted = service("");
        for (int sweep = 1; sweep <= 3; sweep++) {
            restarted.sweep();
            assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull(), "sweep " + sweep);
        }
        assertStored(last);
    }

    /** Without the row of the pause a sweep does not know how far to look back, so what it saw is no whole round. */
    @Test
    void sweep_pauseRowGivesNoAnswer_itsRoundOpensNothing() {
        List<String> first = photos(1, Duration.ofHours(45), null);
        photos(3_400, Duration.ofHours(30), PhotoStatus.READY);
        service.sweep();
        service.sweep();
        now = NOW.plus(Duration.ofHours(10));
        probed.health.onCall = call -> {
            throw new IllegalStateException("the row is away");
        };
        service.sweep();
        probed.health.onCall = call -> { };

        for (int sweep = 1; sweep <= 3; sweep++) {
            service.sweep();
            assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull(), "sweep " + sweep);
        }
        assertStored(first);
    }

    /** No answer is not the answer "no row", whichever of the three reads gives none. */
    @Test
    void sweep_databaseGivesNoAnswer_nothingGoes_nextSweepDeletes() {
        List<String> leftOver = photos(1, RECENT, PhotoStatus.FAILED);
        for (int failing = 1; failing <= 3; failing++) {
            photos.failsAtRead = failing;
            service.sweep();
            assertEquals(failing, photos.reads, "read " + failing + " was asked");
            assertStored(leftOver);
        }

        photos.failsAtRead = 0;
        service.sweep();
        assertGone(leftOver);
    }

    /** Its copies are recorded with the end of the check, so they are never taken for those of another attempt. */
    @Test
    void sweep_checkEndsBetweenTheTwoReads_theCopiesStay() {
        List<String> copies = photos(1, RECENT, PhotoStatus.RECEIVED);
        photos.beforeRead = read -> {
            if (read == 2) {
                photos.know(copies, PhotoStatus.READY);
            }
        };

        service.sweep();

        assertStored(copies);
        assertNull(pauseReasonOrNull());
    }

    /** The operator found the rows lost for good: until the time they set the copies go, and the log says so. */
    @Test
    void sweep_stopOffUntil_copiesGo_thenItHoldsAgain() {
        ListingPhotoSweepService off = service("2026-11-10T15:00:00+07:00");
        assertEquals(List.of(), logged(), "08:00Z is the start itself, so it is over");
        off = service("2026-11-10T18:00:00+07:00");
        assertEquals(List.of("WARN app.listing.media.delete-orphans-until: the safety stop of the listing photos' sweep is"
                + " off until 2026-11-10T11:00:00Z"), logged());
        List<String> copies = photos(7, RECENT, null);
        log.list.clear();

        off.sweep();

        assertGone(copies);
        assertNull(pauseReasonOrNull());
        assertTrue(logged().getFirst().startsWith("WARN") && logged().getFirst().contains(" 21 copies"), logged().toString());

        List<String> later = photos(1, RECENT, null);
        now = Instant.parse("2026-11-10T11:00:00Z");
        off.sweep();
        assertStored(later);
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull());
    }

    /** Left behind for the next incident, it would be the opposite of a stop. */
    @Test
    void stopOffUntil_moreThanADayAheadOrNoTime_refusesTheStart() {
        assertDoesNotThrow(() -> service("2026-11-11T08:00:00Z"));
        assertThrows(IllegalStateException.class, () -> service("2026-11-11T08:00:01Z"));
        assertThrows(RuntimeException.class, () -> service("true"));
        assertDoesNotThrow(() -> service("2026-01-01T00:00:00Z"), "a time that is over does nothing");
    }

    private ListingPhotoSweepService service(String offUntil) {
        ListingPhotoClients clients = new ListingPhotoClients(store, new ScriptedScanner(calls),
                new ScriptedNormalizer(calls));
        ListingPhotoProcessingSettings settings = new ListingPhotoProcessingSettings(true, ScannerKind.NONE, null, 3310,
                Duration.ofSeconds(30), ProcessorKind.NONE, null, 7300, null, Duration.ofSeconds(5),
                Duration.ofMinutes(2), Duration.ofMinutes(5));
        return new ListingPhotoSweepService(photos, new InMemoryListingPhotoJobRepository(calls), clients, settings,
                probed.probes, new TransactionTemplate(new NoDatabaseTransactions()),
                new ListingPhotoOrphanGuard(photos, offUntil, NOW), () -> now);
    }

    private PhotoPauseReason pauseReasonOrNull() {
        return probed.health.row().pauseReasonOrNull();
    }

    private List<String> logged() {
        return log.list.stream().map(event -> event.getLevel() + " " + event.getFormattedMessage()).toList();
    }

    /** The three copies of each photo, made and written that long before {@link #NOW}; no row for null. */
    private List<String> photos(int count, Duration age, PhotoStatus statusOrNull) {
        List<String> keys = new ArrayList<>();
        for (int number = 0; number < count; number++) {
            String photoId = id(age);
            for (VariantKind kind : VariantKind.values()) {
                String key = PhotoObjectKeys.variant(photoId, 1, kind);
                store.stored(Bucket.MEDIA, key, new byte[] {1}, NOW.minus(age));
                keys.add(key);
            }
        }
        if (statusOrNull != null) {
            photos.know(keys, statusOrNull);
        }
        return keys;
    }

    /** An id of that time; of the same time, a later one sorts behind. */
    private String id(Duration age) {
        return PhotoObjectKeys.firstIdOf(NOW.minus(age)).substring(0, 10) + String.format("%016d", ++made);
    }

    private void assertStored(List<String> keys) {
        Set<String> stored = Set.copyOf(store.keys(Bucket.MEDIA));
        assertEquals(List.of(), keys.stream().filter(key -> !stored.contains(key)).toList(), "deleted");
    }

    private void assertGone(List<String> keys) {
        Set<String> stored = Set.copyOf(store.keys(Bucket.MEDIA));
        assertEquals(List.of(), keys.stream().filter(stored::contains).toList(), "still stored");
    }

    /** The rows of the photos and of their copies alone; a test can fail one read of them, or act before it. */
    private static final class RowsOfPhotos extends InMemoryListingPhotoRepository {

        private final Map<String, PhotoStatus> known = new HashMap<>();
        private final Set<StoredVariant> recorded = new HashSet<>();
        private IntConsumer beforeRead = read -> { };
        /** Which read gives no answer, counted from 1 since the last sweep began; 0 for none. */
        private int failsAtRead;
        private int reads;
        /** When the failed photos ended; null for long ago. */
        private Instant failedAtOrNull;

        /** The photos of these keys in that state; a READY one has these copies. */
        private void know(List<String> keys, PhotoStatus status) {
            keys.stream().map(key -> PhotoObjectKeys.variantOf(key).orElseThrow()).forEach(copy -> {
                known.put(copy.photoId(), status);
                if (status == PhotoStatus.READY) {
                    recorded.add(copy);
                }
            });
        }

        @Override
        public List<ReceivedSource> findReceivedBefore(Instant before, int limit) {
            reads = 0;
            return List.of();
        }

        @Override
        public Set<String> findSettledPhotoIds(Collection<String> photoIds) {
            read();
            Set<String> withCopies = recorded.stream().map(StoredVariant::photoId).collect(Collectors.toSet());
            return photoIds.stream().filter(id -> known.get(id) == PhotoStatus.FAILED
                    || known.get(id) == PhotoStatus.REJECTED
                    || known.get(id) == PhotoStatus.READY && withCopies.contains(id)).collect(Collectors.toSet());
        }

        @Override
        public Set<String> findFailedAfter(Collection<String> photoIds, Instant after) {
            read();
            return failedAtOrNull == null || !failedAtOrNull.isAfter(after) ? Set.of()
                    : photoIds.stream().filter(id -> known.get(id) != PhotoStatus.READY).collect(Collectors.toSet());
        }

        @Override
        public Set<StoredVariant> findVariantKeysOf(Collection<String> photoIds) {
            read();
            Set<String> asked = Set.copyOf(photoIds);
            return recorded.stream().filter(copy -> asked.contains(copy.photoId())).collect(Collectors.toSet());
        }

        private void read() {
            beforeRead.accept(++reads);
            if (reads == failsAtRead) {
                throw new IllegalStateException("the database is away");
            }
        }
    }
}
