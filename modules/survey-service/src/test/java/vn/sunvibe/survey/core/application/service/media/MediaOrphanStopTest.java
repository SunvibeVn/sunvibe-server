package vn.sunvibe.survey.core.application.service.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import vn.sunvibe.media.common.ProbeResult;
import vn.sunvibe.media.common.SourceFormat;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.media.processor.ImageNormalizer;
import vn.sunvibe.media.scan.MalwareScanner;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.survey.core.application.shared.media.MediaIncidentRecorder;
import vn.sunvibe.survey.core.domain.model.media.MediaIncidentKind;
import vn.sunvibe.survey.core.domain.model.media.MediaVariant;
import vn.sunvibe.survey.core.domain.model.media.PauseReason;
import vn.sunvibe.survey.core.domain.model.media.SurveyMediaId;
import vn.sunvibe.survey.core.testsupport.InMemoryIntakeHealth;
import vn.sunvibe.survey.core.testsupport.InMemoryListingRuns;
import vn.sunvibe.survey.core.testsupport.InMemoryMediaIncidents;
import vn.sunvibe.survey.core.testsupport.InMemoryMediaRepositories;
import vn.sunvibe.survey.core.testsupport.InMemoryMediaStore;
import vn.sunvibe.survey.core.testsupport.MediaFixture;
import vn.sunvibe.survey.core.testsupport.MutableMediaSwitches;
import vn.sunvibe.survey.core.testsupport.RecordingProbeRequests;
import vn.sunvibe.survey.core.testsupport.TestTransactions;

/**
 * SV-213: the sweep and the full listing delete nothing under {@code media/} when an abnormal share of the objects has
 * no stored row (an empty or wrongly restored database); they open the ORPHAN_OVERDUE incident and pause intake
 * instead. A normal share goes as before (survey-media spec 4.4 step 4, A-17).
 */
class MediaOrphanStopTest {

    private static final Instant NOW = MediaFixture.T0.plus(Duration.ofDays(60));
    private static final String TOKEN = "RUNNER0000000000000000001A";

    private final AtomicReference<Instant> now = new AtomicReference<>(NOW);
    private final List<String> journal = new ArrayList<>();
    private final InMemoryMediaRepositories.Media media = new InMemoryMediaRepositories.Media(journal);
    /** The rows are gone, as while a restore runs under the API. */
    private boolean rowsLost;
    private final InMemoryMediaRepositories.Variants variants = new InMemoryMediaRepositories.Variants() {
        @Override
        public Set<String> findStoredKeys(Collection<String> keys) {
            return rowsLost ? Set.of() : super.findStoredKeys(keys);
        }
    };
    private final InMemoryMediaStore store = new InMemoryMediaStore(journal);
    private final InMemoryIntakeHealth health = new InMemoryIntakeHealth().open(NOW);
    private final InMemoryMediaIncidents incidents = new InMemoryMediaIncidents(health);
    private final InMemoryListingRuns runs = new InMemoryListingRuns();
    private final RecordingProbeRequests probeRequests = new RecordingProbeRequests();
    private final TestTransactions transactions = new TestTransactions();
    private int photos;

    // ==================== the sweep ====================

    @Test
    void sweep_emptyDatabase_deletesNothingUnderMedia_opensIncidentAndPauses() {
        List<String> objects = photos(7, Duration.ofHours(3), false);

        assertTrue(sweeper().sweep(), "the sweep itself completed");

        assertAllStored(objects);
        assertEquals(1, incidents.open().size());
        assertEquals(MediaIncidentKind.ORPHAN_OVERDUE, incidents.open().get(0).kind());
        assertEquals(7, incidents.open().get(0).count(), "one per photo, not per object");
        assertEquals(PauseReason.DELETION_OVERDUE, health.row.pauseReason());
    }

    /** The raw source has its own hour (survey-media BR-4): nothing over 55 minutes is usable, whatever the rows say. */
    @Test
    void sweep_emptyDatabase_quarantineStillCleaned() {
        photos(7, Duration.ofHours(3), false);
        List<String> sources = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            String key = "quarantine/" + id(NOW.minus(Duration.ofHours(1))) + "/1";
            store.putAged(Bucket.QUARANTINE, key, NOW.minus(Duration.ofMinutes(56)));
            sources.add(key);
        }

        sweeper().sweep();

        sources.forEach(key -> assertFalse(store.holds(Bucket.QUARANTINE, key), key));
    }

    /** Nobody repairs anything: what was kept at first is kept as long as the database does not know it. */
    @Test
    void sweep_stopReached_timePasses_keepsTheSameObjects() {
        List<String> lost = new ArrayList<>(photos(5, Duration.ofMinutes(47 * 60 + 30), false));
        lost.addAll(photos(5, Duration.ofHours(20), false));
        photos(8, Duration.ofHours(5), true);
        MediaSweeper sweeper = sweeper();
        sweeper.sweep();
        assertAllStored(lost);
        assertEquals(PauseReason.DELETION_OVERDUE, health.row.pauseReason());

        for (int hour = 1; hour <= 72; hour++) {
            now.set(NOW.plus(Duration.ofHours(hour)));
            sweeper.sweep();
            assertAllStored(lost);
            assertNotNull(health.row.intakePausedSince(), "after " + hour + " hours");
        }
    }

    /** Two quiet days give the sweep too few objects to judge by: it looks further back until it can. */
    @Test
    void sweep_emptyDatabase_quietWindow_deletesNothing() {
        List<String> old = photos(10, Duration.ofDays(20), false);
        List<String> recent = photos(1, Duration.ofHours(3), false);

        sweeper().sweep();

        assertAllStored(old);
        assertAllStored(recent);
        assertNotNull(health.row.intakePausedSince());
    }

    /** A database restored to ten days ago still knows the old photos: the most recent ones decide, not the oldest. */
    @Test
    void sweep_wronglyRestoredDatabase_quietWindow_deletesNothing() {
        photos(50, Duration.ofDays(30), true);
        photos(8, Duration.ofDays(5), false);
        List<String> recent = photos(1, Duration.ofHours(3), false);

        sweeper().sweep();

        assertAllStored(recent);
        assertNotNull(health.row.intakePausedSince());
    }

    /** The operator confirmed that the rows are gone for good: the override lets the orphans go (runbook 6.1). */
    @Test
    void sweep_force_deletes() {
        List<String> orphans = photos(7, Duration.ofHours(3), false);

        sweeper(true).sweep();

        assertAllGone(orphans);
        assertNull(health.row.intakePausedSince());
    }

    /** A database restored to 20 hours ago: a minority of the two days' objects, but every one of the last page. */
    @Test
    void sweep_wronglyRestoredDatabase_lastPageWithoutRows_deletesNothing() {
        photos(700, Duration.ofHours(40), true);
        List<String> lost = photos(110, Duration.ofHours(3), false);

        sweeper().sweep();

        assertAllStored(lost);
        assertEquals(110, incidents.open().get(0).count());
    }

    /**
     * The limit of the stop: a restore that lost half of the recent photos or fewer looks like left-overs, and they go.
     * The runbook has the operator compare database and bucket before the first start (scripts/ops/README.md 4).
     */
    @Test
    void sweep_restoredDatabase_atMostHalfWithoutRows_isNotRecognised() {
        photos(100, Duration.ofHours(40), true);
        List<String> lost = photos(80, Duration.ofHours(3), false);

        sweeper().sweep();

        assertAllGone(lost);
    }

    @Test
    void sweep_normalShare_deletesTheOrphansAsBefore() {
        List<String> stored = photos(10, Duration.ofHours(5), true);
        List<String> orphans = photos(2, Duration.ofHours(3), false);

        sweeper().sweep();

        assertAllStored(stored);
        assertAllGone(orphans);
        assertTrue(incidents.open().isEmpty(), "no orphan was over 24 hours");
        assertNull(health.row.intakePausedSince());
    }

    /** The share of the restore reconciliation: more than half, so exactly half still goes. */
    @Test
    void sweep_exactlyHalf_deletes_oneMoreStops() {
        photos(5, Duration.ofHours(5), true);
        List<String> half = photos(5, Duration.ofHours(3), false);

        sweeper().sweep();
        assertAllGone(half);

        List<String> more = photos(6, Duration.ofHours(3), false);
        sweeper().sweep();
        assertAllStored(more);
    }

    /** Below 20 objects no share is judged (the reconciliation's sample): a first photo's crash must not pause intake. */
    @Test
    void sweep_belowTheSample_deletes() {
        List<String> orphans = photos(6, Duration.ofHours(3), false);

        sweeper().sweep();

        assertAllGone(orphans);
        assertNull(health.row.intakePausedSince());
    }

    @Test
    void sweep_databaseCorrected_nextSweepResumesAndClosesTheIncident() {
        List<String> objects = photos(7, Duration.ofHours(3), false);
        sweeper().sweep();
        assertNotNull(health.row.intakePausedSince());
        rows(objects);

        sweeper().sweep();

        assertAllStored(objects);
        assertNull(health.row.intakePausedSince());
        assertTrue(incidents.open().isEmpty());
    }

    // ==================== the full listing ====================

    @Test
    void listing_emptyDatabase_deletesNothing_countsThemUndeletedAndPauses() {
        List<String> objects = photos(8, Duration.ofDays(20), false);

        assertTrue(listing().runOnce());

        assertAllStored(objects);
        assertEquals(24, runs.run.undeletedCount());
        assertNotNull(runs.run.finishedAtOrNull(), "it listed to the end");
        assertTrue(runs.blocksResume(), "a clean sweep must not open intake again");
        assertEquals(MediaIncidentKind.ORPHAN_OVERDUE, incidents.open().get(0).kind());
        assertEquals(8, incidents.open().get(0).count());
        assertEquals(PauseReason.DELETION_OVERDUE, health.row.pauseReason());
        assertEquals(0, probeRequests.store, "the store is well: the database is in doubt");
    }

    /** Held orphans under 24 hours are no overdue deletion of their own: the stop records them all the same. */
    @Test
    void listing_emptyDatabase_orphansUnder24Hours_incidentAndPauseToo() {
        photos(8, Duration.ofHours(5), false);

        listing().runOnce();

        assertEquals(8, incidents.open().get(0).count());
        assertNotNull(health.row.intakePausedSince());
    }

    /** The rows end in the middle of the first page: its own share is small, and still nothing of it may go. */
    @Test
    void listing_wronglyRestoredDatabase_judgedBeforeTheFirstDelete() {
        photos(300, Duration.ofDays(30), true);
        List<String> lost = photos(400, Duration.ofDays(10), false);

        listing().runOnce();

        assertAllStored(lost);
        assertEquals(1200, runs.run.undeletedCount());
    }

    /** The last two days are judged as the sweep judges them, so one loop never deletes what the other one holds. */
    @Test
    void listing_recentRowsMissing_smallShareOfItsPage_deletesNothing() {
        photos(200, Duration.ofDays(30), true);
        List<String> lost = photos(8, Duration.ofHours(5), false);

        listing().runOnce();

        assertAllStored(lost);
    }

    @Test
    void listing_normalShare_deletesTheOrphansAsBefore() {
        List<String> stored = photos(30, Duration.ofDays(20), true);
        List<String> orphans = photos(3, Duration.ofDays(10), false);

        listing().runOnce();

        assertAllStored(stored);
        assertAllGone(orphans);
        assertEquals(0, runs.run.undeletedCount());
        assertEquals(99, runs.run.keysSeen(), "the judging pass counts no key");
        assertEquals(3, incidents.open().get(0).count(), "over 24 hours: overdue, as before");
    }

    @Test
    void listing_force_deletes() {
        List<String> orphans = photos(8, Duration.ofDays(20), false);

        listing(true).runOnce();

        assertAllGone(orphans);
        assertEquals(0, runs.run.undeletedCount());
    }

    @Test
    void listing_stopReached_nextDays_keepTheSameObjects() {
        photos(40, Duration.ofDays(20), true);
        List<String> lost = new ArrayList<>(photos(5, Duration.ofMinutes(47 * 60 + 30), false));
        lost.addAll(photos(5, Duration.ofHours(20), false));
        photos(8, Duration.ofHours(5), true);
        MediaFullListingJob listing = listing();

        for (int day = 0; day <= 3; day++) {
            now.set(NOW.plus(Duration.ofHours(25L * day)));
            listing.runOnce();
            assertAllStored(lost);
            assertTrue(runs.blocksResume(), "day " + day);
        }
    }

    /** Old rows are lost and the recent ones are sound: the sweep's window alone would not show it. */
    @Test
    void listing_oldRowsMissing_recentOnesSound_deletesNothing() {
        List<String> lost = photos(40, Duration.ofDays(30), false);
        photos(20, Duration.ofHours(3), true);

        listing().runOnce();

        assertAllStored(lost);
        assertEquals(120, runs.run.undeletedCount());
    }

    /** A run that resumes judges the whole bucket again, not only what is left of it. */
    @Test
    void listing_resumedRun_judgesFromTheStart() {
        List<String> before = photos(40, Duration.ofDays(30), false);
        photos(20, Duration.ofHours(5), true);
        List<String> rest = photos(1, Duration.ofHours(3), false);
        resumeAfter(before.get(before.size() - 1));

        listing().runOnce();

        assertAllStored(before);
        assertAllStored(rest);
    }

    /** The rows vanish after a sound first page (a restore under the running API): the second page stops the run. */
    @Test
    void listing_rowsLostAfterJudging_laterPageDeletesNothing() {
        photos(1, Duration.ofDays(40), false);
        photos(340, Duration.ofDays(30), true);
        List<String> later = photos(100, Duration.ofDays(20), true);
        photos(7, Duration.ofHours(5), true);
        // the run's first page, two judging pages and the recent window come before its second page
        onListing(5, () -> rowsLost = true);

        listing().runOnce();

        assertAllStored(later);
        assertTrue(runs.run.undeletedCount() >= 300, "counted as not deleted");
        assertTrue(runs.blocksResume());
    }

    /** The rows come back while the run judges: the page's first answer is out of date and nothing of it may go. */
    @Test
    void listing_rowsBackAfterJudging_orphansOfThePageReadAgain() {
        photos(30, Duration.ofDays(20), true);
        List<String> late = photos(2, Duration.ofDays(10), false);
        onListing(3, () -> rows(late));

        listing().runOnce();

        assertAllStored(late);
        assertTrue(incidents.open().isEmpty(), "they are no orphans");
        assertNull(health.row.intakePausedSince());
    }

    /**
     * survey-media spec A-18, BR-18 (SV-069): what a page found is recorded once its progress is written, and kept when
     * the listing of a later page fails.
     */
    @Test
    void listing_laterPageFails_firstPageStaysRecorded() {
        List<String> orphans = photos(1, Duration.ofDays(40), false);
        List<String> stored = photos(340, Duration.ofDays(30), true);
        photos(7, Duration.ofHours(5), true);
        store.mediaPagesBeforeListFailure = 4;

        listing().runOnce();

        assertAllGone(orphans);
        assertNull(runs.run.finishedAtOrNull(), "the run stopped at its second page");
        assertEquals(stored.get(996), runs.run.startAfterKeyOrNull(), "it goes on after its first 1,000 keys");
        assertEquals(1, incidents.open().get(0).count());
        assertEquals(PauseReason.DELETION_OVERDUE, health.row.pauseReason());
        assertEquals(1, probeRequests.store);
    }

    /** No answer means no judgement: nothing goes, the overdue orphan is recorded, and the page is read again later. */
    @Test
    void listing_storeStopsAnsweringWhileJudging_deletesNothing_keepsItsKey() {
        List<String> orphans = photos(1, Duration.ofDays(10), false);
        store.mediaPagesBeforeListFailure = 1;

        listing().runOnce();

        assertAllStored(orphans);
        assertNull(runs.run.finishedAtOrNull());
        assertNull(runs.run.startAfterKeyOrNull());
        assertEquals(1, probeRequests.store);
        assertEquals(1, incidents.open().get(0).count());
        assertNotNull(health.row.intakePausedSince());
    }

    @Test
    void listing_leaseLostWhileJudging_deletesNothing() {
        List<String> orphans = photos(1, Duration.ofHours(3), false);
        runs.progressBeforeLeaseLost = 0;

        listing().runOnce();

        assertAllStored(orphans);
        assertEquals("ANOTHER", runs.run.leaseTokenOrNull());
        assertNull(runs.run.finishedAtOrNull());
    }

    /** Reading the recent window renews no lease on the way: it is checked once more before the first delete. */
    @Test
    void listing_leaseLostWhileReadingTheRecentWindow_deletesNothing() {
        photos(30, Duration.ofDays(20), true);
        List<String> orphans = photos(1, Duration.ofDays(10), false);
        runs.progressBeforeLeaseLost = 1;

        listing().runOnce();

        assertAllStored(orphans);
        assertEquals("ANOTHER", runs.run.leaseTokenOrNull());
    }

    // ==================== helpers ====================

    private MediaSweeper sweeper() {
        return sweeper(false);
    }

    private MediaSweeper sweeper(boolean force) {
        MediaProbeRunner probes = new MediaProbeRunner(store, new PassingScanner(), new PassingNormalizer(), health,
                now::get);
        return new MediaSweeper(media, new InMemoryMediaRepositories.Sets(journal),
                new InMemoryMediaRepositories.Jobs(journal), new MediaOrphanGuard(store, variants, force), store,
                new InMemoryMediaRepositories.Counters(journal, media), new InMemoryMediaRepositories.BodySlots(journal),
                health, new MediaIncidentRecorder(incidents, transactions), new MutableMediaSwitches(), probes, runs,
                now::get, transactions);
    }

    private MediaFullListingJob listing() {
        return listing(false);
    }

    private MediaFullListingJob listing(boolean force) {
        return new MediaFullListingJob(runs, new MediaOrphanGuard(store, variants, force), store,
                new MediaIncidentRecorder(incidents, transactions), health, now::get, () -> TOKEN, probeRequests);
    }

    /** The three objects of each photo, created and written at that age, with or without its stored rows. */
    private List<String> photos(int count, Duration age, boolean withRows) {
        List<String> keys = new ArrayList<>();
        Instant at = NOW.minus(age);
        for (int i = 0; i < count; i++) {
            String id = id(at);
            for (VariantKind kind : VariantKind.values()) {
                String key = "media/" + id + "/1/" + kind;
                store.putAged(Bucket.MEDIA, key, at);
                keys.add(key);
            }
        }
        if (withRows) {
            rows(keys);
        }
        return keys;
    }

    private void rows(List<String> keys) {
        for (int i = 0; i < keys.size(); i += 3) {
            List<MediaVariant> rows = new ArrayList<>();
            for (String key : keys.subList(i, i + 3)) {
                VariantKind kind = VariantKind.valueOf(key.substring(key.lastIndexOf('/') + 1));
                rows.add(new MediaVariant(kind, 1, key, MediaFixture.sha(1), 1L, 40, 30, "test-9", NOW));
            }
            variants.saveAll(SurveyMediaId.of(keys.get(i).split("/")[1]), rows);
        }
    }

    /** A ULID of that time; later calls sort after earlier ones of the same time. */
    private String id(Instant at) {
        return MediaSweeper.ulidTime(at) + String.format("%016d", ++photos);
    }

    /** Runs the action at the start of the n-th listing. */
    private void onListing(int n, Runnable action) {
        int[] listings = {0};
        store.beforeList = () -> {
            if (++listings[0] == n) {
                action.run();
            }
        };
    }

    private void resumeAfter(String key) {
        runs.startIfDue("KILLED", NOW.minusSeconds(60), NOW, NOW.minusSeconds(600));
        assertTrue(runs.progress(1, "KILLED", key, 24, 0, NOW.minusSeconds(60)));
    }

    private void assertAllStored(List<String> keys) {
        assertEquals(List.of(), keys.stream().filter(key -> !store.holds(Bucket.MEDIA, key)).toList(), "deleted");
    }

    private void assertAllGone(List<String> keys) {
        assertEquals(List.of(), keys.stream().filter(key -> store.holds(Bucket.MEDIA, key)).toList(), "still stored");
    }

    private static final class PassingScanner implements MalwareScanner {
        @Override
        public ScanVerdict scan(InputStream content) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ProbeResult probe(Instant at) {
            return ProbeResult.PASSED;
        }
    }

    private static final class PassingNormalizer implements ImageNormalizer {
        @Override
        public Optional<SourceFormat> detect(InputStream source, long length) {
            throw new UnsupportedOperationException();
        }

        @Override
        public NormalizeResult normalize(InputStream source, long length) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ProbeResult probe() {
            return ProbeResult.PASSED;
        }

        @Override
        public String processorVersion() {
            return "test-9";
        }
    }
}
