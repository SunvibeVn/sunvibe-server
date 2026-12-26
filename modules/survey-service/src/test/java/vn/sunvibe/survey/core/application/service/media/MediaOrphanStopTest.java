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
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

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
import vn.sunvibe.survey.core.domain.model.media.EvidenceCategory;
import vn.sunvibe.survey.core.domain.model.media.SurveyMedia;
import vn.sunvibe.survey.core.domain.model.media.RemovalKind;
import vn.sunvibe.survey.core.domain.model.media.MediaStatusReason;
import vn.sunvibe.survey.core.domain.model.media.MediaStatus;
import vn.sunvibe.survey.core.domain.model.media.MediaPlacement;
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
 * SV-213: the sweep and the full listing delete an object under {@code media/} only when the row of its photo proves it a
 * left-over. While another object without a stored row is there (an empty or wrongly restored database) they delete
 * none; they open the ORPHAN_OVERDUE incident and pause intake instead (survey-media spec 4.4 step 4, A-17).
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

    @Test
    void sweep_emptyDatabase_quietWindow_deletesNothing() {
        List<String> old = photos(10, Duration.ofDays(20), false);
        List<String> recent = photos(1, Duration.ofHours(3), false);

        sweeper().sweep();

        assertAllStored(old);
        assertAllStored(recent);
        assertNotNull(health.row.intakePausedSince());
    }

    /** A database restored to ten days ago still knows the old photos. */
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

        assertEquals(1, warningsOf(() -> sweeper(true).sweep()));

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

    /** One photo that the database does not know is enough, however many it knows; the left-overs wait with it. */
    @Test
    void sweep_oneUnknownPhotoAmongMany_nothingGoes() {
        photos(100, Duration.ofHours(40), true);
        List<String> leftOvers = photosEnded(2, Duration.ofHours(14), MediaStatus.FAILED);
        List<String> lost = photos(1, Duration.ofHours(3), false);

        sweeper().sweep();

        assertAllStored(lost);
        assertAllStored(leftOvers);
        assertEquals(3, incidents.open().get(0).count());

        rows(lost);
        sweeper().sweep();
        assertAllStored(lost);
        assertAllGone(leftOvers);
        assertNull(health.row.intakePausedSince());
    }

    /** What the row of a photo proves (SV-213): the states that no photo leaves and that have no picture of their own. */
    @ParameterizedTest
    @EnumSource
    void sweep_eachStateOfThePhoto(MediaStatus status) {
        List<String> objects = photosEnded(1, Duration.ofHours(14), status);

        sweeper().sweep();

        if (Set.of(MediaStatus.READY, MediaStatus.REJECTED, MediaStatus.FAILED, MediaStatus.CANCELLED).contains(status)) {
            assertAllGone(objects);
            assertNull(health.row.intakePausedSince());
        } else {
            assertAllStored(objects);
            assertEquals(status == MediaStatus.PROCESSING, health.row.intakePausedSince() == null,
                    "a check that is not over says nothing yet; no other state explains these objects");
        }
    }

    /** Behind an older backup the sweep itself ends a photo whose objects may be good: they wait half a day. */
    @Test
    void sweep_photoEndedLessThan12HoursAgo_objectsWait_intakeOpen() {
        List<String> objects = photosEnded(1, Duration.ofHours(12).minusMillis(1), MediaStatus.FAILED);

        sweeper().sweep();
        assertAllStored(objects);
        assertNull(health.row.intakePausedSince());

        now.set(NOW.plusMillis(1));
        sweeper().sweep();
        assertAllGone(objects);
    }

    /** Removed while it was checked, so it was never ready in any later database either: its objects go at once. */
    @Test
    void sweep_removedPhotoEndedJustNow_objectsGo() {
        List<String> objects = photosEnded(1, Duration.ofHours(1), MediaStatus.CANCELLED);

        sweeper().sweep();

        assertAllGone(objects);
        assertNull(health.row.intakePausedSince());
    }

    /** After a long downtime a check can end long after its objects were written: over 24 hours is overdue as ever. */
    @Test
    void sweep_waitingObjectsOver24Hours_stayAndAreRecorded() {
        SurveyMedia photo = photo(Duration.ofHours(1), MediaStatus.FAILED);
        media.put(photo);
        String key = "media/" + photo.getId() + "/0/" + VariantKind.FULL;
        store.putAged(Bucket.MEDIA, key, NOW.minus(Duration.ofHours(25)));

        sweeper().sweep();

        assertAllStored(List.of(key));
        assertEquals(MediaIncidentKind.ORPHAN_OVERDUE, incidents.open().get(0).kind());
        assertNotNull(health.row.intakePausedSince());
    }

    /** A name of the right length that is no photo id stops the deletes like any other unknown object. */
    @Test
    void sweep_nameThatIsNoPhotoId_isHeld() {
        String key = "media/" + "Z".repeat(26) + "/1/FULL";
        store.putAged(Bucket.MEDIA, key, NOW.minus(Duration.ofHours(3)));

        sweeper().sweep();

        assertAllStored(List.of(key));
        assertEquals(1, incidents.open().get(0).count());
    }

    /** The photo became ready between the two reads: its objects are its pictures. */
    @Test
    void sweep_photoReadyMeanwhile_itsObjectsStay() {
        SurveyMedia photo = photo(Duration.ofHours(3), MediaStatus.READY);
        List<String> objects = photo.getVariants().stream().map(MediaVariant::storageKey).toList();
        objects.forEach(key -> store.putAged(Bucket.MEDIA, key, NOW.minus(Duration.ofHours(3))));
        media.put(photo);

        sweeper().sweep();

        assertAllStored(objects);
        assertNull(health.row.intakePausedSince());
    }

    /** The unknown photo is the older one: while it is held, the objects of the photo ended after it stay as well. */
    @Test
    void sweep_unknownPhotoOlderThanAnEndedOne_bothStayWhileNothingIsRepaired() {
        List<String> lost = photos(1, Duration.ofHours(3), false);
        List<String> ended = photosEnded(1, Duration.ofHours(2), MediaStatus.FAILED);
        MediaSweeper sweeper = sweeper();

        for (int halfHour = 0; halfHour <= 144; halfHour++) {
            now.set(NOW.plus(Duration.ofMinutes(30L * halfHour)));
            sweeper.sweep();
            assertAllStored(lost);
            assertAllStored(ended);
            assertNotNull(health.row.intakePausedSince(), "after " + halfHour + " half hours");
        }

        rows(lost);
        sweeper.sweep();
        sweeper.sweep();
        assertAllStored(lost);
        assertAllGone(ended);
        assertNull(health.row.intakePausedSince());
    }

    /** The pause is written at the end of the sweep that found its reason, so the view begins an hour earlier. */
    @Test
    void recentStart_48HoursBack_and49BeforeThePauseWhileItRuns() {
        Instant pausedSince = NOW.minus(Duration.ofDays(5));

        assertEquals("media/" + MediaSweeper.ulidTime(NOW.minus(Duration.ofHours(48))),
                MediaOrphanGuard.recentStart(NOW, null));
        assertEquals("media/" + MediaSweeper.ulidTime(pausedSince.minus(Duration.ofHours(49))),
                MediaOrphanGuard.recentStart(NOW, pausedSince));
    }

    /** A ready photo without any recorded variant explains no object. */
    @Test
    void sweep_readyPhotoWithoutVariantRows_objectsStay() {
        SurveyMedia ready = photo(Duration.ofHours(14), MediaStatus.READY);
        media.put(InMemoryMediaRepositories.withoutVariants(ready));
        String key = "media/" + ready.getId() + "/1/" + VariantKind.FULL;
        store.putAged(Bucket.MEDIA, key, NOW.minus(Duration.ofHours(14)));

        sweeper().sweep();

        assertAllStored(List.of(key));
        assertNotNull(health.row.intakePausedSince());
    }

    /** A photo that ended just now is neither deleted nor counted, so the run blocks no resume. */
    @Test
    void listing_photoEndedLessThan12HoursAgo_objectsWait() {
        List<String> objects = photosEnded(1, Duration.ofHours(11), MediaStatus.FAILED);

        listing().runOnce();

        assertAllStored(objects);
        assertEquals(0, runs.run.undeletedCount());
        assertFalse(runs.blocksResume());
    }

    /** Behind an older backup only the listing sees such a photo: the pause lasts until its next run, not one sweep. */
    @Test
    void listing_photoOlderThanTheSweepsWindow_endedJustNow_keepsThePause() {
        SurveyMedia photo = photo(Duration.ofDays(3), MediaStatus.PROCESSING);
        photo.fail(NOW.minus(Duration.ofHours(1)));
        photo.markSourceDeleted(NOW.minus(Duration.ofHours(1)));
        media.put(photo);
        String key = "media/" + photo.getId() + "/0/" + VariantKind.FULL;
        store.putAged(Bucket.MEDIA, key, NOW.minus(Duration.ofDays(3)));

        listing().runOnce();
        sweeper().sweep();
        sweeper().sweep();

        assertAllStored(List.of(key));
        assertEquals(1, runs.run.undeletedCount());
        assertNotNull(health.row.intakePausedSince());

        now.set(NOW.plus(Duration.ofHours(25)));
        listing().runOnce();
        assertAllGone(List.of(key));
        assertFalse(runs.blocksResume());
    }

    @Test
    void sweep_leftOversOfEndedPhotos_go() {
        List<String> stored = photos(10, Duration.ofHours(5), true);
        List<String> orphans = photosEnded(2, Duration.ofHours(14), MediaStatus.REJECTED);

        sweeper().sweep();

        assertAllStored(stored);
        assertAllGone(orphans);
        assertTrue(incidents.open().isEmpty(), "no orphan was over 24 hours");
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

    /** The rows end in the middle of the first page. */
    @Test
    void listing_wronglyRestoredDatabase_judgedBeforeTheFirstDelete() {
        photos(300, Duration.ofDays(30), true);
        List<String> lost = photos(400, Duration.ofDays(10), false);

        listing().runOnce();

        assertAllStored(lost);
        assertEquals(1200, runs.run.undeletedCount());
    }

    @Test
    void listing_recentRowsMissing_deletesNothing() {
        photos(200, Duration.ofDays(30), true);
        List<String> lost = photos(8, Duration.ofHours(5), false);

        listing().runOnce();

        assertAllStored(lost);
    }

    @Test
    void listing_leftOversOfEndedPhotos_go() {
        List<String> stored = photos(30, Duration.ofDays(20), true);
        List<String> orphans = photosEnded(3, Duration.ofDays(10), MediaStatus.FAILED);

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

        assertEquals(1, warningsOf(() -> listing(true).runOnce()));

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

    /** Old rows are lost and the recent ones are sound: the sweep's window does not show it. */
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
        photosEnded(1, Duration.ofDays(40), MediaStatus.FAILED);
        photos(340, Duration.ofDays(30), true);
        List<String> later = photos(100, Duration.ofDays(20), true);
        photos(7, Duration.ofHours(5), true);
        // the run's first page and two judging pages come before its second page
        onListing(4, () -> rowsLost = true);

        listing().runOnce();

        assertAllStored(later);
        assertTrue(runs.run.undeletedCount() >= 300, "counted as not deleted");
        assertTrue(runs.blocksResume());
    }

    /** The rows come back while the run judges: the page's first answer is out of date and nothing of it may go. */
    @Test
    void listing_rowsBackAfterJudging_orphansOfThePageReadAgain() {
        photos(30, Duration.ofDays(20), true);
        List<String> late = photosEnded(2, Duration.ofDays(10), MediaStatus.FAILED);
        onListing(2, () -> rows(late));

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
        List<String> orphans = photosEnded(1, Duration.ofDays(40), MediaStatus.FAILED);
        List<String> stored = photos(340, Duration.ofDays(30), true);
        photos(7, Duration.ofHours(5), true);
        store.mediaPagesBeforeListFailure = 3;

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

    // ==================== helpers ====================

    private MediaSweeper sweeper() {
        return sweeper(false);
    }

    private MediaSweeper sweeper(boolean force) {
        MediaProbeRunner probes = new MediaProbeRunner(store, new PassingScanner(), new PassingNormalizer(), health,
                now::get);
        return new MediaSweeper(media, new InMemoryMediaRepositories.Sets(journal),
                new InMemoryMediaRepositories.Jobs(journal), new MediaOrphanGuard(store, media, variants, force), store,
                new InMemoryMediaRepositories.Counters(journal, media), new InMemoryMediaRepositories.BodySlots(journal),
                health, new MediaIncidentRecorder(incidents, transactions), new MutableMediaSwitches(), probes, runs,
                now::get, transactions);
    }

    private MediaFullListingJob listing() {
        return listing(false);
    }

    private MediaFullListingJob listing(boolean force) {
        return new MediaFullListingJob(runs, new MediaOrphanGuard(store, media, variants, force), store,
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

    /** How often a pass said how many objects only the override lets go. */
    private static long warningsOf(Runnable pass) {
        Logger logger = (Logger) LoggerFactory.getLogger(MediaOrphanGuard.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            pass.run();
        } finally {
            logger.detachAppender(appender);
        }
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(line -> line.matches(".*safety stop is off .*: [0-9]+ object.*")).count();
    }

    /** The objects of a first attempt of photos that ended in the state at that age, READY ones with a second attempt. */
    private List<String> photosEnded(int count, Duration age, MediaStatus status) {
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            SurveyMedia photo = photo(age, status);
            media.put(photo);
            for (VariantKind kind : VariantKind.values()) {
                String key = "media/" + photo.getId() + "/0/" + kind;
                store.putAged(Bucket.MEDIA, key, NOW.minus(age));
                keys.add(key);
            }
        }
        return keys;
    }

    private SurveyMedia photo(Duration age, MediaStatus status) {
        Instant at = NOW.minus(age);
        String id = id(at);
        SurveyMedia photo = SurveyMedia.create(SurveyMediaId.of(id), MediaFixture.CHECKLIST, "KEY" + id, photos,
                MediaPlacement.asset(), EvidenceCategory.EXTERIOR_ACCESS, null, MediaFixture.SALE, 1000L,
                MediaFixture.sha(photos), at);
        if (status == MediaStatus.AWAITING_CONTENT) {
            return photo;
        }
        photo.claim(TOKEN, "quarantine/" + id + "/1", at);
        if (status == MediaStatus.RECEIVING) {
            return photo;
        }
        if (status == MediaStatus.UPLOAD_EXPIRED) {
            photo.expire(at);
            return photo;
        }
        photo.commit("quarantine/" + id + "/1", 1000L,
                status == MediaStatus.PROCESSING ? NOW.minus(Duration.ofMinutes(30)) : at);
        switch (status) {
            case READY -> photo.ready(variantsOf(id), SourceFormat.JPEG, at);
            case REJECTED -> photo.reject(MediaStatusReason.UNREADABLE, at);
            case FAILED -> photo.fail(at);
            case CANCELLED -> {
                photo.remove(RemovalKind.HOLDER, MediaFixture.SALE, null, null, at);
                photo.cancel(at);
            }
            default -> {
                return photo;
            }
        }
        photo.markSourceDeleted(at);
        return photo;
    }

    private static List<MediaVariant> variantsOf(String id) {
        return Stream.of(VariantKind.values()).map(kind -> new MediaVariant(kind, 1, "media/" + id + "/1/" + kind,
                MediaFixture.sha(1), 1L, 40, 30, "test-9", NOW)).toList();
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
