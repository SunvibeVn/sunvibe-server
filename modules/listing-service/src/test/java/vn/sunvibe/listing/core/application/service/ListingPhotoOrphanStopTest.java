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
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoJobRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryMediaStore;
import vn.sunvibe.listing.core.testsupport.NoDatabaseTransactions;
import vn.sunvibe.listing.core.testsupport.ProbedIntake;
import vn.sunvibe.listing.core.testsupport.ScriptedNormalizer;
import vn.sunvibe.listing.core.testsupport.ScriptedScanner;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.StoreUnavailableException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SV-396: the sweep deletes no copy when an abnormal share of the stored copies has no row, as behind an empty or wrongly
 * restored database; it pauses the photo intake instead. The rules are those of survey's stop (SV-213). A photo has three
 * copies, so 7 photos are the 21 objects a share is judged from.
 */
class ListingPhotoOrphanStopTest {

    private static final Instant NOW = Instant.parse("2026-11-10T08:00:00Z");
    private static final Duration RECENT = Duration.ofHours(3);

    private final Logger logger = (Logger) LoggerFactory.getLogger(ListingPhotoOrphanGuard.class);
    private final ListAppender<ILoggingEvent> log = new ListAppender<>();
    private final List<String> calls = new ArrayList<>();
    private final RowsOfCopies photos = new RowsOfCopies();
    private final InMemoryMediaStore store = new InMemoryMediaStore(calls);
    private final ProbedIntake probed = new ProbedIntake(true);
    private final ListingPhotoSweepService service = service(false);
    private int made;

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
    void sweep_emptyDatabase_noCopyGoes_intakePaused() {
        List<String> copies = photos(7, RECENT, false);

        service.sweep();

        assertStored(copies);
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull());
        assertEquals(1, log.list.size());
        assertEquals(Level.ERROR, log.list.getFirst().getLevel());
        assertTrue(log.list.getFirst().getFormattedMessage().contains("21 of 21"), log.list.toString());
    }

    /** ADR-011 decision 5: no source stays an hour. None that old is used any more, whatever the rows say. */
    @Test
    void sweep_emptyDatabase_oldSourcesStillGo() {
        photos(7, RECENT, false);
        for (int number = 0; number < 25; number++) {
            store.stored(Bucket.QUARANTINE, PhotoObjectKeys.source(id(Duration.ofHours(1)), id(Duration.ofHours(1))),
                    new byte[] {1}, NOW.minus(Duration.ofMinutes(55)));
        }

        service.sweep();

        assertEquals(List.of(), store.keys(Bucket.QUARANTINE));
    }

    @Test
    void sweep_normalShare_leftOversGo() {
        List<String> named = photos(10, Duration.ofHours(5), true);
        List<String> leftOver = photos(2, RECENT, false);

        service.sweep();

        assertStored(named);
        assertGone(leftOver);
        assertNull(pauseReasonOrNull());
        assertEquals(List.of(), log.list);
    }

    /** More than half stops: exactly half still goes. */
    @Test
    void sweep_exactlyHalf_goes_oneMoreStays() {
        photos(5, Duration.ofHours(5), true);
        List<String> half = photos(5, RECENT, false);
        service.sweep();
        assertGone(half);

        List<String> more = photos(6, RECENT, false);
        service.sweep();
        assertStored(more);
    }

    /** Fewer than 20 copies are no evidence: the left-overs of the first photos must not close the intake. */
    @Test
    void sweep_belowTheSample_leftOversGo() {
        List<String> leftOver = photos(6, RECENT, false);

        service.sweep();

        assertGone(leftOver);
        assertNull(pauseReasonOrNull());
    }

    /** Two quiet days hold too few copies to judge by, so older ones are asked about too. */
    @Test
    void sweep_emptyDatabase_quietDays_noCopyGoes() {
        List<String> copies = photos(10, Duration.ofDays(20), false);
        copies.addAll(photos(1, RECENT, false));

        service.sweep();

        assertStored(copies);
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull());
    }

    /** A database restored to ten days ago still knows the old photos: the newest copies decide. */
    @Test
    void sweep_restoredToAnEarlierDay_quietDays_noCopyGoes() {
        photos(50, Duration.ofDays(30), true);
        photos(8, Duration.ofDays(5), false);
        List<String> recent = photos(1, RECENT, false);

        service.sweep();

        assertStored(recent);
    }

    /** Restored to 20 hours ago: a minority of the two days' copies, but most of those of the last page. */
    @Test
    void sweep_lastPageWithoutRows_noCopyGoes() {
        photos(700, Duration.ofHours(40), true);
        List<String> lost = photos(110, RECENT, false);

        service.sweep();

        assertStored(lost);
    }

    /** One sweep takes ten pages; what stands behind them says as much about the database. */
    @Test
    void sweep_rowsMissingBeyondItsTenPages_nothingBeforeThemGoes() {
        List<String> first = photos(1, Duration.ofHours(45), false);
        photos(3_400, Duration.ofHours(40), true);
        photos(400, RECENT, false);

        service.sweep();

        assertStored(first);
    }

    /** No answer is not the answer "no row": the second page's fails, and the left-over of the first one waits too. */
    @Test
    void sweep_databaseGivesNoAnswerForOnePage_nothingGoes_nextSweepDeletes() {
        List<String> leftOver = photos(1, Duration.ofHours(45), false);
        photos(340, Duration.ofHours(40), true);
        photos.failsAtRead = 2;

        service.sweep();
        assertStored(leftOver);

        photos.failsAtRead = 0;
        service.sweep();
        assertGone(leftOver);
    }

    /** The same while the share is being judged, whoever gives no answer. */
    @Test
    void sweep_noAnswerWhileJudging_nothingGoes() {
        List<String> leftOver = photos(1, RECENT, false);
        photos(10, RECENT, true);
        photos.failsAtRead = 2;
        service.sweep();
        assertStored(leftOver);

        photos.failsAtRead = 0;
        int[] lists = {0};
        store.onCall = call -> {
            if (call.startsWith("store.list MEDIA") && ++lists[0] == 2) {
                throw new StoreUnavailableException(StoreUnavailableException.CONNECTION);
            }
        };
        service.sweep();
        assertEquals(2, lists[0]);
        assertStored(leftOver);

        store.onCall = call -> { };
        service.sweep();
        assertGone(leftOver);
    }

    /** The rows come back between the first look and the delete: what a row names by then stays. */
    @Test
    void sweep_rowsBackWhileJudging_theirCopiesStay() {
        photos(20, Duration.ofHours(5), true);
        List<String> late = photos(2, RECENT, false);
        List<String> leftOver = photos(1, RECENT, false);
        photos.beforeRead = read -> {
            if (read == 2) {
                photos.name(late);
            }
        };

        service.sweep();

        assertStored(late);
        assertGone(leftOver);
    }

    @Test
    void sweep_databaseCorrected_nextSweepOpensTheIntake() {
        List<String> copies = photos(7, RECENT, false);
        service.sweep();
        assertEquals(PhotoPauseReason.DELETION_OVERDUE, pauseReasonOrNull());
        photos.name(copies);

        service.sweep();

        assertStored(copies);
        assertNull(pauseReasonOrNull());
    }

    /** The operator found the rows lost for good: with the setting the copies go, and the log says so. */
    @Test
    void sweep_force_copiesGo() {
        List<String> copies = photos(7, RECENT, false);

        service(true).sweep();

        assertGone(copies);
        assertNull(pauseReasonOrNull());
        assertEquals(List.of(Level.WARN, Level.WARN), log.list.stream().map(ILoggingEvent::getLevel).toList());
    }

    private ListingPhotoSweepService service(boolean force) {
        ListingPhotoClients clients = new ListingPhotoClients(store, new ScriptedScanner(calls),
                new ScriptedNormalizer(calls));
        ListingPhotoProcessingSettings settings = new ListingPhotoProcessingSettings(true, ScannerKind.NONE, null, 3310,
                Duration.ofSeconds(30), ProcessorKind.NONE, null, 7300, null, Duration.ofSeconds(5),
                Duration.ofMinutes(2), Duration.ofMinutes(5));
        return new ListingPhotoSweepService(photos, new InMemoryListingPhotoJobRepository(calls), clients, settings,
                probed.probes, new TransactionTemplate(new NoDatabaseTransactions()),
                new ListingPhotoOrphanGuard(photos, clients, force), () -> NOW);
    }

    private PhotoPauseReason pauseReasonOrNull() {
        return probed.health.row().pauseReasonOrNull();
    }

    /** The three copies of each photo, made and written that long ago, with or without their rows. */
    private List<String> photos(int count, Duration age, boolean withRows) {
        List<String> keys = new ArrayList<>();
        for (int number = 0; number < count; number++) {
            String photoId = id(age);
            for (VariantKind kind : VariantKind.values()) {
                String key = PhotoObjectKeys.variant(photoId, 1, kind);
                store.stored(Bucket.MEDIA, key, new byte[] {1}, NOW.minus(age));
                keys.add(key);
            }
        }
        if (withRows) {
            photos.name(keys);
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

    /** The rows of the copies alone; a test can fail one read of them, or act before it. */
    private static final class RowsOfCopies extends InMemoryListingPhotoRepository {

        private final Set<StoredVariant> rows = new HashSet<>();
        private IntConsumer beforeRead = read -> { };
        /** Which read gives no answer, counted from 1 since the last sweep began; 0 for none. */
        private int failsAtRead;
        private int reads;

        private void name(List<String> keys) {
            keys.forEach(key -> rows.add(PhotoObjectKeys.variantOf(key).orElseThrow()));
        }

        @Override
        public List<ReceivedSource> findReceivedBefore(Instant before, int limit) {
            reads = 0;
            return List.of();
        }

        @Override
        public Set<StoredVariant> findVariantKeysOf(Collection<String> photoIds) {
            beforeRead.accept(++reads);
            if (reads == failsAtRead) {
                throw new IllegalStateException("the database is away");
            }
            Set<String> asked = Set.copyOf(photoIds);
            return rows.stream().filter(row -> asked.contains(row.photoId())).collect(Collectors.toSet());
        }
    }
}
