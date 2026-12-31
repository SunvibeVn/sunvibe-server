package vn.sunvibe.listing.core.application.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.PessimisticLockingFailureException;
import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.application.shared.PublicPhotoSweepTimes;
import vn.sunvibe.listing.core.application.shared.external.imagehost.ImageHostUnavailableException;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoCopyRepository.Failure;
import vn.sunvibe.listing.core.testsupport.NoDatabaseTransactions;
import vn.sunvibe.listing.core.testsupport.NoLockWaits;
import vn.sunvibe.listing.core.testsupport.ReadyPhotos;
import vn.sunvibe.listing.core.testsupport.RecordingImageHostPort;
import vn.sunvibe.listing.core.testsupport.RecordingPublicPhotoStore;
import vn.sunvibe.shared.outbox.ListingPhotoRemovalEvent;
import vn.sunvibe.shared.transaction.CommandTransaction;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.LISTING;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.NOW;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.ON;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.SWITCHED_OFF;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.drawn;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.row;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode.LEASE_ENDED;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState.COPYING;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState.GONE;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState.LIVE;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState.REMOVING;

/**
 * The sweep of the public photo store (listing-publish E06-S14 spec 5.10, 5.11, 5.13): which keys stay, what it does to
 * the others and in which order, what it asks of the image host, and what it does first while publication is off. The
 * doubles of the store and of the image host refuse a call inside a transaction.
 */
class ListingPublicPhotoSweepServiceTest {

    private static final Duration CALL = Duration.ofSeconds(10);

    private final Logger logger = (Logger) LoggerFactory.getLogger(ListingPublicPhotoSweepService.class);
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

    /** ADR-013 amendment, point 3. An attempt that nobody claimed yet has no lease that could have ended. */
    @Test
    void sweep_liveOrValidOrUnclaimedAttempt_left() {
        World world = new World(ON);
        world.recorded(1, LIVE);
        world.copies.copying(2, 1, NOW.plusSeconds(1));
        world.copies.copies.insertAttempt(ReadyPhotos.imageId(3), ReadyPhotos.photoId(3), LISTING, 1, NOW, NOW);
        world.stored(1, 2, 3);
        world.copies.calls.clear();

        world.service.sweep();

        assertAll(
                () -> assertEquals(List.of("list null"), world.copies.calls),
                () -> assertEquals(Set.copyOf(keysOf(1, 2, 3)), world.store.objects.keySet()),
                () -> assertEquals(List.of(row(1, LIVE), row(2, COPYING), row(3, COPYING)), world.copies.recorded()),
                () -> assertEquals(List.of(), errors()));
    }

    /** The record moves first, and is committed: then nothing can put the copy live while its files go. */
    @Test
    void sweep_lapsedAttempt_failurePathCommittedThenDeleted() {
        World world = new World(ON);
        world.copies.ready.in(1, 1, SpaceLabel.BEDROOM, true);
        world.copies.copying(1, 1, NOW);
        world.stored(1);
        List<PhotoCopyState> atTheDelete = new ArrayList<>();
        world.store.before = call -> {
            if (call.startsWith("delete")) {
                atTheDelete.add(world.copies.copy(ReadyPhotos.imageId(1)).state());
            }
        };

        world.service.sweep();

        String keys = keysOf(1).toString();
        assertAll(
                () -> assertEquals(List.of(REMOVING), atTheDelete),
                () -> assertEquals(List.of("list null", "lockRow", "beginRemoval", "reviews", "findReadyPhotos",
                        "insertAttempt", "delete " + keys, "purge " + keys), world.copies.calls),
                () -> assertEquals(LEASE_ENDED, world.copies.copies.stored(ReadyPhotos.imageId(1)).codeOrNull()),
                () -> assertEquals(2, world.copies.copy(drawn(1)).attemptNo()),
                () -> assertEquals(Set.of(), world.store.objects.keySet()),
                () -> assertEquals(List.of("LISTING_PHOTO_COPY_ATTEMPT_FAILED photoId=" + ReadyPhotos.photoId(1)
                        + " code=LEASE_ENDED attempt=1"), lines(Level.WARN)),
                () -> assertEquals(List.of(), errors()));
    }

    /** The due work of this instance does not see it, so the sweep itself says that a photo waits for an operator. */
    @Test
    void sweep_lapsedLastAttempt_photoFailedAndNamed() {
        World world = new World(ON);
        world.copies.ready.in(1, 1, SpaceLabel.BEDROOM, true);
        world.copies.ready.in(1, 2, SpaceLabel.BEDROOM, false);
        world.copies.copying(1, 6, NOW);
        world.copies.copying(2, 6, NOW);
        world.stored(1, 2);

        world.service.sweep();

        assertAll(
                () -> assertEquals(Map.of(ReadyPhotos.photoId(1), new Failure(LISTING, LEASE_ENDED, 6, NOW),
                        ReadyPhotos.photoId(2), new Failure(LISTING, LEASE_ENDED, 6, NOW)), world.copies.copies.failures()),
                () -> assertEquals(Set.of(), world.store.objects.keySet()),
                () -> assertEquals(List.of("LISTING_PHOTO_COPIES_FAILED code=LEASE_ENDED photos=2 firstPhotoId="
                        + ReadyPhotos.photoId(1)), errors()));
    }

    /**
     * Its worker judged the lease in time and commits while the sweep waits for the listing's row: the copy is public, so
     * its files stay.
     */
    @Test
    void sweep_lapsedAttemptWentLiveMeanwhile_left() {
        World world = new World(ON);
        world.copies.copying(1, 1, NOW);
        world.stored(1);
        world.copies.whileRowLocks = () -> world.recorded(1, LIVE);

        world.service.sweep();

        assertAll(
                () -> assertEquals(List.of(row(1, LIVE)), world.copies.recorded()),
                () -> assertEquals(Set.copyOf(keysOf(1)), world.store.objects.keySet()),
                () -> assertEquals(List.of(), errors()));
    }

    /** The attempt keeps its record, so the due work or the next sweep comes back to it. */
    @Test
    void sweep_lapsedAttemptOfAHeldListing_leftOthersGo() {
        World world = new World(ON);
        world.copies.copying(1, 1, NOW);
        world.stored(1, 2);
        world.copies.whileRowLocks = ListingPublicPhotoSweepServiceTest::held;

        world.service.sweep();

        assertAll(
                () -> assertEquals(List.of(row(1, COPYING)), world.copies.recorded()),
                () -> assertEquals(Set.copyOf(keysOf(1)), world.store.objects.keySet()),
                () -> assertEquals(List.of("LISTING_PUBLIC_PHOTO_SWEEP_UNRECORDED count=2"), errors()),
                () -> assertEquals(NOW, world.times.countedFrom()));
    }

    /** Its own path is at work and asks the addresses, so a purge that fails here is no news either. */
    @Test
    void sweep_removing_deletedNoAlert() {
        World world = new World(ON);
        world.recorded(1, REMOVING);
        world.copies.copies.beginRemoval(world.copies.copying(2, 1, NOW.plusSeconds(60)), NOW, null);
        world.stored(1, 2);
        world.copies.calls.clear();
        world.host.before = call -> hostOut();

        world.service.sweep();

        String keys = keysOf(1, 2).toString();
        assertAll(
                () -> assertEquals(List.of("list null", "delete " + keys, "purge " + keys), world.copies.calls),
                () -> assertEquals(Set.of(), world.store.objects.keySet()),
                () -> assertEquals(List.of(row(1, REMOVING), row(2, REMOVING)), world.copies.recorded()),
                () -> assertEquals(List.of(), errors()));
    }

    /** Nobody else would ever come back to these addresses. */
    @Test
    void sweep_goneOrNoRecord_deletedPurgedAskedOneError() {
        World world = new World(ON);
        world.recorded(1, GONE);
        world.stored(1, 2);

        world.service.sweep();

        String keys = keysOf(1, 2).toString();
        assertAll(
                () -> assertEquals(List.of("list null", "delete " + keys, "purge " + keys, "ask " + keys),
                        world.copies.calls),
                () -> assertEquals(Set.of(), world.store.objects.keySet()),
                () -> assertEquals(List.of(CALL, CALL), world.store.given()),
                () -> assertEquals(List.of(CALL, CALL), world.host.given()),
                () -> assertEquals(List.of("LISTING_PUBLIC_PHOTO_SWEEP_UNRECORDED count=4"), errors()));
    }

    /** Somebody else writes to the store. A key that only looks like a live copy's is not one of its two. */
    @Test
    void sweep_keyOfAnotherForm_ownError() {
        World world = new World(ON);
        world.recorded(10, LIVE);
        world.stored(10);
        List<String> foreign = Stream.of("x.jpg", ReadyPhotos.imageId(10) + "/800.jpg",
                ReadyPhotos.imageId(10).toUpperCase(Locale.ROOT) + "/1600.jpg").sorted().toList();
        foreign.forEach(world::object);

        world.service.sweep();

        assertAll(
                () -> assertEquals(List.of("list null", "delete " + foreign, "purge " + foreign, "ask " + foreign),
                        world.copies.calls),
                () -> assertEquals(Set.copyOf(keysOf(10)), world.store.objects.keySet()),
                () -> assertEquals(List.of("LISTING_PUBLIC_PHOTO_SWEEP_FOREIGN_KEYS count=3"), errors()));
    }

    @Test
    void sweep_404OnlyAfterTheSecondPurge_noStillPublic() {
        World world = new World(ON);
        world.stored(1);
        List<String> keys = keysOf(1);
        world.host.answers.put(keys.getFirst(), 200);
        world.host.before = call -> {
            if (call.equals("purge " + List.of(keys.getFirst()))) {
                world.host.answers.clear();
            }
        };

        world.service.sweep();

        assertAll(
                () -> assertEquals(List.of("purge " + keys, "ask " + keys, "purge " + List.of(keys.getFirst()),
                        "ask " + List.of(keys.getFirst())), world.copies.calls.subList(2, 6)),
                () -> assertEquals(6, world.copies.calls.size()),
                () -> assertEquals(List.of("LISTING_PUBLIC_PHOTO_SWEEP_UNRECORDED count=2"), errors()));
    }

    /** The next sweep cannot take them up, as their objects are in no list any more: the line sends the operator there. */
    @Test
    void sweep_addressNever404_stillPublicCounted() {
        World world = new World(ON);
        world.stored(1, 2);
        world.host.answers.put(keysOf(1).getFirst(), 200);
        world.host.answers.put(keysOf(2).getLast(), 0);

        world.service.sweep();

        assertAll(
                () -> assertEquals(List.of("LISTING_PUBLIC_PHOTO_SWEEP_UNRECORDED count=4",
                        "LISTING_PUBLIC_PHOTO_SWEEP_STILL_PUBLIC count=2"), errors()),
                () -> assertEquals(2, world.calls("purge").size()),
                () -> assertEquals(NOW, world.times.countedFrom()));
    }

    /** One place of the edge that answers 404 proves nothing for the others, so an address without its purge counts. */
    @Test
    void sweep_purgeFailsTwice_stillPublicCounted() {
        World world = new World(ON);
        world.stored(1);
        world.host.before = call -> {
            if (call.startsWith("purge")) {
                hostOut();
            }
        };

        world.service.sweep();

        assertAll(
                () -> assertEquals(Collections.nCopies(2, "purge " + keysOf(1)), world.calls("purge")),
                () -> assertEquals(List.of("LISTING_PUBLIC_PHOTO_SWEEP_UNRECORDED count=2",
                        "LISTING_PUBLIC_PHOTO_SWEEP_STILL_PUBLIC count=2"), errors()),
                () -> assertEquals(NOW, world.times.countedFrom()));
    }

    /** Race R-7: a copy that goes live while the sweep runs is judged by its record as it is after the list. */
    @Test
    void sweep_listFirstThenRecords() {
        World world = new World(ON);
        world.copies.copying(1, 1, NOW);
        world.stored(1);
        world.store.before = call -> world.recorded(1, LIVE);

        world.service.sweep();

        assertAll(
                () -> assertEquals(List.of("list null"), world.copies.calls),
                () -> assertEquals(Set.copyOf(keysOf(1)), world.store.objects.keySet()),
                () -> assertEquals(List.of(row(1, LIVE)), world.copies.recorded()));
    }

    @Test
    void sweep_threePages_allRead() {
        World world = new World(ON);
        world.recorded(1, LIVE);
        world.stored(1, 2, 3, 4, 5);
        world.store.pageSize = 4;

        world.service.sweep();

        assertAll(
                () -> assertEquals(List.of("list null", "list " + keysOf(2).getLast(), "list " + keysOf(4).getLast()),
                        world.calls("list")),
                () -> assertEquals(Set.copyOf(keysOf(1)), world.store.objects.keySet()),
                () -> assertEquals(List.of("LISTING_PUBLIC_PHOTO_SWEEP_UNRECORDED count=8"), errors()));
    }

    /** 30 addresses are what one purge takes, and 10 are asked at a time (spec 3.5, 5.11). */
    @Test
    void sweep_seventyAddresses_purgesOf30() {
        World world = new World(ON);
        int[] numbers = IntStream.rangeClosed(1, 35).toArray();
        world.stored(numbers);
        List<String> keys = keysOf(numbers).stream().sorted().toList();

        world.service.sweep();

        assertAll(
                () -> assertEquals(List.of("purge " + keys.subList(0, 30), "purge " + keys.subList(30, 60),
                        "purge " + keys.subList(60, 70)), world.copies.calls.subList(2, 5)),
                () -> assertEquals(IntStream.range(0, 7).mapToObj(ten -> "ask " + keys.subList(ten * 10, ten * 10 + 10))
                        .toList(), world.copies.calls.subList(5, 12)),
                () -> assertEquals(12, world.copies.calls.size()),
                () -> assertEquals(List.of("LISTING_PUBLIC_PHOTO_SWEEP_UNRECORDED count=70"), errors()));
    }

    /** The next run finds the same keys again. What this one deleted is still told: it is in no list any more. */
    @Test
    void sweep_listOrDeleteFails_failedNotFinished() {
        for (String failing : List.of("list " + keysOf(1).getLast(), "delete " + keysOf(2))) {
            log.list.clear();
            World world = new World(ON);
            world.stored(1, 2);
            world.store.pageSize = 2;
            world.store.before = call -> {
                world.time = world.time.plusSeconds(1);
                if (call.equals(failing)) {
                    throw new PhotoStoreUnavailableException(null);
                }
            };

            world.service.sweep();

            assertAll(failing,
                    () -> assertEquals(List.of("LISTING_PUBLIC_PHOTO_SWEEP_UNRECORDED count=2",
                            "LISTING_PUBLIC_PHOTO_SWEEP_FAILED code=PUBLIC_STORE_UNAVAILABLE"), errors()),
                    () -> assertEquals(Set.copyOf(keysOf(2)), world.store.objects.keySet()),
                    () -> assertEquals(World.STARTED, world.times.countedFrom()),
                    () -> assertEquals(List.of(), lines(Level.INFO)));
        }
    }

    /** An error nobody expects ends the run in the same way: the loop comes again, and operations hear of it. */
    @Test
    void sweep_databaseFails_failedUnexpected() {
        World world = new World(ON);
        world.copies.copying(1, 1, NOW);
        world.stored(1);
        world.copies.whileRowLocks = () -> {
            throw new IllegalStateException("no connection for " + keysOf(1));
        };

        world.service.sweep();

        assertAll(
                () -> assertEquals(List.of("LISTING_PUBLIC_PHOTO_SWEEP_FAILED code=UNEXPECTED"), errors()),
                () -> assertEquals(Set.copyOf(keysOf(1)), world.store.objects.keySet()),
                () -> assertEquals(World.STARTED, world.times.countedFrom()),
                () -> assertNoKeyNorException(1));
    }

    @Test
    void sweep_end_countedFinished() {
        World world = new World(ON);
        world.recorded(1, LIVE);
        world.recorded(2, REMOVING);
        world.stored(1, 2, 3);
        world.store.before = call -> world.time = world.time.plusSeconds(1);

        world.service.sweep();

        assertAll(
                () -> assertEquals(List.of("LISTING_PUBLIC_PHOTO_SWEEP deleted=4 listed=6"), lines(Level.INFO)),
                () -> assertEquals(NOW.plusSeconds(2), world.times.countedFrom()));

        log.list.clear();
        world.service.sweep();

        assertAll(
                () -> assertEquals(List.of("LISTING_PUBLIC_PHOTO_SWEEP deleted=0 listed=2"), lines(Level.INFO)),
                () -> assertEquals(NOW.plusSeconds(3), world.times.countedFrom()));
    }

    /**
     * Spec 5.10: a copy may be live before the listing job ever stored a fingerprint with photos, so the job alone would
     * leave it public. The sweep comes to every listing, however many there are.
     */
    @Test
    void sweep_publicationOff_everyListingWithACopyConverged() {
        World world = new World(SWITCHED_OFF);
        int[] numbers = IntStream.rangeClosed(1, 205).toArray();
        for (int number : numbers) {
            world.listing(number);
            world.live(number, listingId(number));
        }
        world.stored(1);

        world.service.sweep();

        assertAll(
                () -> assertTrue(world.copies.copies.stored().stream().allMatch(row -> row.copy().state() == REMOVING)),
                () -> assertEquals(IntStream.of(numbers).mapToObj(number ->
                        ListingPhotoRemovalEvent.now(listingId(number))).toList(), world.copies.outbox.events()),
                () -> assertEquals(Set.of(), world.store.objects.keySet()),
                () -> assertEquals(List.of(), errors()),
                () -> assertEquals(NOW, world.times.countedFrom()));
    }

    /** One held row must not keep the photos of the other listings public. */
    @Test
    void sweep_oneListingHeld_passedOverCounted() {
        World world = new World(SWITCHED_OFF);
        for (int number : new int[] {1, 2, 3}) {
            world.listing(number);
            world.live(number, listingId(number));
        }
        world.stored(1, 2, 3);
        world.copies.whileRowLocks = () -> {
            if (world.calls("lockRow").size() == 2) {
                held();
            }
        };

        world.service.sweep();

        assertAll(
                () -> assertEquals(List.of(row(1, REMOVING), row(2, LIVE), row(3, REMOVING)), world.copies.recorded()),
                () -> assertEquals(Set.copyOf(keysOf(2)), world.store.objects.keySet()),
                () -> assertEquals(List.of("LISTING_PUBLIC_PHOTO_SWEEP_LISTINGS_BUSY count=1"), errors()),
                () -> assertEquals(NOW, world.times.countedFrom()));
    }

    @Test
    void sweep_publicationOn_noConvergence() {
        World world = new World(ON);
        world.recorded(1, LIVE);

        world.service.sweep();

        assertAll(
                () -> assertEquals(List.of("list null"), world.copies.calls),
                () -> assertEquals(List.of(row(1, LIVE)), world.copies.recorded()));
    }

    /** Spec 5.11: the operator finds the cause in the store's own log; a key in ours would be an address to open. */
    @Test
    void foreignKeyFound_logNamesNoKey() {
        World world = new World(ON);
        world.stored(1);
        world.object("somebody-elses-folder/x.jpg");
        world.host.before = call -> {
            throw new IllegalStateException("no answer to " + call);
        };

        world.service.sweep();

        assertAll(
                () -> assertEquals(List.of("LISTING_PUBLIC_PHOTO_SWEEP_UNRECORDED count=2",
                        "LISTING_PUBLIC_PHOTO_SWEEP_FOREIGN_KEYS count=1",
                        "LISTING_PUBLIC_PHOTO_SWEEP_STILL_PUBLIC count=3"), errors()),
                () -> assertNoKeyNorException(1));
    }

    private void assertNoKeyNorException(int number) {
        for (ILoggingEvent event : log.list) {
            assertFalse(event.getFormattedMessage().contains(ReadyPhotos.imageId(number))
                    || event.getFormattedMessage().contains(".jpg"), event::getFormattedMessage);
            assertEquals(null, event.getThrowableProxy());
        }
    }

    private static List<String> keysOf(int... numbers) {
        return IntStream.of(numbers).boxed().flatMap(number -> PhotoCopy.keysOf(ReadyPhotos.imageId(number)).stream())
                .toList();
    }

    private static String listingId(int number) {
        return String.format("01JFQ9P%019d", number);
    }

    private static void held() {
        throw new PessimisticLockingFailureException("the row is held");
    }

    private static void hostOut() {
        throw new ImageHostUnavailableException();
    }

    private List<String> errors() {
        return lines(Level.ERROR);
    }

    private List<String> lines(Level level) {
        return log.list.stream().filter(event -> event.getLevel() == level).map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    /** The sweep over the copies of one listing, with the clock, the store and the image host of a test. */
    private static final class World {

        private static final Instant STARTED = NOW.minusSeconds(600);

        private final PhotoCopyWorld copies = new PhotoCopyWorld();
        private final RecordingPublicPhotoStore store = new RecordingPublicPhotoStore(copies.calls);
        private final RecordingImageHostPort host = new RecordingImageHostPort(copies.calls);
        private final PublicPhotoSweepTimes times = new PublicPhotoSweepTimes(STARTED);
        private final ListingPublicPhotoSweepService service;
        private Instant time = NOW;

        private World(PhotoPublicationSettings settings) {
            CommandTransaction commands = new CommandTransaction(new NoLockWaits() {
                @Override
                public boolean isWaitEnded(RuntimeException failure) {
                    return failure instanceof PessimisticLockingFailureException;
                }
            }, new NoDatabaseTransactions());
            service = new ListingPublicPhotoSweepService(copies.copies, copies.steps(settings), settings, store, host,
                    times, commands, () -> time);
        }

        /** The two objects of a copy, whether it is on record or not. */
        private void stored(int... numbers) {
            keysOf(numbers).forEach(this::object);
        }

        private void object(String key) {
            store.objects.put(key, new byte[1]);
        }

        /** A copy that went live an hour ago, in the state it has now. */
        private void recorded(int number, PhotoCopyState state) {
            record(number, LISTING, state);
        }

        private void live(int number, String listingId) {
            record(number, listingId, LIVE);
        }

        private void record(int number, String listingId, PhotoCopyState state) {
            Instant live = NOW.minusSeconds(3_600);
            copies.copies.put(new PhotoCopy(ReadyPhotos.imageId(number), ReadyPhotos.photoId(number), listingId, state, 1,
                    live, "lease-" + number, live.plusSeconds(120), live, state == LIVE ? null : NOW.minusSeconds(60),
                    null, 0), null);
        }

        private void listing(int number) {
            copies.listings.replace(PhotoCopyWorld.listing(listingId(number), ListingState.PUBLISHED));
        }

        private List<String> calls(String kind) {
            return copies.calls.stream().filter(call -> call.startsWith(kind)).toList();
        }
    }
}
