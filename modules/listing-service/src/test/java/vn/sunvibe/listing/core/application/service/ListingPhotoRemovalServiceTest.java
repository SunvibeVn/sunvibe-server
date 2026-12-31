package vn.sunvibe.listing.core.application.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.listing.core.application.shared.external.imagehost.ImageHostUnavailableException;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.application.usecase.PhotoRemovalFailedException;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoCopyRepository.Stored;
import vn.sunvibe.listing.core.testsupport.NoDatabaseTransactions;
import vn.sunvibe.listing.core.testsupport.ReadyPhotos;
import vn.sunvibe.listing.core.testsupport.RecordingImageHostPort;
import vn.sunvibe.listing.core.testsupport.RecordingPublicPhotoStore;
import vn.sunvibe.shared.outbox.ListingPhotoRemovalEvent;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.LISTING;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.NOW;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.row;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode.PUBLIC_STORE_UNAVAILABLE;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode.PURGE_FAILED;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode.STILL_PUBLIC;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode.UNEXPECTED;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState.GONE;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState.REMOVING;

/**
 * One delivery of the removal event (listing-publish E06-S14 spec 5.7, 5.13): which copies it takes, what it asks the
 * store and the image host in how much time, and what a failure leaves behind. The doubles refuse a call inside a
 * transaction.
 */
class ListingPhotoRemovalServiceTest {

    private static final Duration ALL_THE_TIME = Duration.ofSeconds(8);

    private final Logger logger = (Logger) LoggerFactory.getLogger(ListingPhotoRemovalService.class);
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

    /** ADR-013 decision 7: the objects, then the edge, then the proof; only 404 from every address makes a copy gone. */
    @Test
    void remove_liveCopies_deletedPurgedAskedGone() {
        World world = new World();
        world.leaving(1);
        world.leaving(2);
        world.stored(3);

        world.service.removeCopies(LISTING);

        String keys = keysOf(1, 2).toString();
        assertAll(
                () -> assertEquals(List.of("delete " + keys, "purge " + keys, "ask " + keys, "begin", "markGone", "commit"),
                        world.copies.calls),
                () -> assertEquals(List.of(row(1, GONE), row(2, GONE)), world.copies.recorded()),
                () -> assertEquals(NOW, world.record(1).goneAtOrNull()),
                () -> assertEquals(Set.copyOf(keysOf(3)), world.store.objects.keySet()),
                () -> assertEquals(List.of(ALL_THE_TIME), world.store.given()),
                () -> assertEquals(List.of(ALL_THE_TIME, ALL_THE_TIME), world.host.given()),
                () -> assertEquals(List.of(), world.copies.outbox.events()),
                () -> assertEquals(List.of(), log.list));
    }

    /** EG-1: 15 copies are the 30 addresses of one purge. The rest is not lost when this process ends after the commit. */
    @Test
    void remove_moreThan15_nextEventInTheSameTransaction() {
        World world = new World();
        IntStream.rangeClosed(1, 17).forEach(world::leaving);

        world.service.removeCopies(LISTING);
        List<String> first = List.copyOf(world.copies.calls);
        List<String> afterTheFirst = world.copies.recorded();
        world.service.removeCopies(LISTING);

        assertAll(
                () -> assertEquals("delete " + keysOf(IntStream.rangeClosed(1, 15).toArray()), first.getFirst()),
                () -> assertEquals(List.of("begin", "markGone", "append " + ListingPhotoRemovalEvent.TYPE, "commit"),
                        first.subList(3, first.size())),
                () -> assertEquals(List.of(row(15, GONE), row(16, REMOVING), row(17, REMOVING)),
                        afterTheFirst.subList(14, 17)),
                () -> assertEquals(List.of(row(16, GONE), row(17, GONE)), world.copies.recorded().subList(15, 17)),
                () -> assertEquals(List.of(ListingPhotoRemovalEvent.now(LISTING)), world.copies.outbox.events()));
    }

    /** The event is delivered at least once, so a second delivery finds nothing and asks nobody. */
    @Test
    void remove_nothingLeft_noCall() {
        World world = new World();
        world.leaving(1);
        world.service.removeCopies(LISTING);
        world.copies.calls.clear();

        world.service.removeCopies(LISTING);

        assertEquals(List.of(), world.copies.calls);
    }

    /** AC of the alerts: operations hear of the first failure of a copy at once, not of each later one. */
    @Test
    void remove_storeFailsOnce_errorAtOnceGoneAtTheNext() {
        World once = new World();
        once.leaving(1);
        once.leaving(2);
        once.store.before = call -> storeOut();
        PhotoRemovalFailedException thrown = once.fails();
        List<Integer> failures = List.of(once.failures(1), once.failures(2));
        List<String> afterTheFailure = once.copies.recorded();
        List<String> errors = lines(Level.ERROR);
        once.store.before = call -> { };
        once.service.removeCopies(LISTING);

        assertAll(
                () -> assertEquals("the removal of public photo copies is not finished: PUBLIC_STORE_UNAVAILABLE",
                        thrown.getMessage()),
                () -> assertEquals(List.of(row(1, REMOVING), row(2, REMOVING)), afterTheFailure),
                () -> assertEquals(List.of(1, 1), failures),
                () -> assertEquals(List.of(removalFailed(1, PUBLIC_STORE_UNAVAILABLE),
                        removalFailed(2, PUBLIC_STORE_UNAVAILABLE)), errors),
                () -> assertEquals(List.of(row(1, GONE), row(2, GONE)), once.copies.recorded()),
                () -> assertEquals(errors, lines(Level.ERROR)),
                () -> assertEquals(List.of(), lines(Level.WARN)));

        log.list.clear();
        World twice = new World();
        twice.leaving(1);
        twice.store.before = call -> storeOut();
        twice.fails();
        twice.fails();

        assertAll(
                () -> assertEquals(2, twice.failures(1)),
                () -> assertEquals(List.of(removalFailed(1, PUBLIC_STORE_UNAVAILABLE)), lines(Level.ERROR)),
                () -> assertEquals(List.of(removalFailed(1, PUBLIC_STORE_UNAVAILABLE)), lines(Level.WARN)));
    }

    @Test
    void remove_purgeRefused_purgeFailed() {
        World world = new World();
        world.leaving(1);
        world.host.before = call -> hostOut();

        assertEquals(PURGE_FAILED, world.failsWith());

        String keys = keysOf(1).toString();
        assertAll(
                () -> assertEquals(List.of("delete " + keys, "purge " + keys, "begin", "recordRemovalFailure PURGE_FAILED",
                        "commit"), world.copies.calls),
                () -> assertEquals(List.of(row(1, REMOVING)), world.copies.recorded()),
                () -> assertEquals(List.of(), world.copies.outbox.events()));
    }

    /** One address that still answers keeps all of them on record; only its own copy is counted and named. */
    @Test
    void remove_oneAddressAnswers200Or0_stillPublicNoneGone() {
        for (int status : new int[] {200, 0, 403}) {
            log.list.clear();
            World world = new World();
            world.leaving(1);
            world.leaving(2);
            world.host.answers.put(keysOf(2).getLast(), status);

            assertEquals(STILL_PUBLIC, world.failsWith(), "an address that answers " + status);

            assertAll("an address that answers " + status,
                    () -> assertEquals(List.of(row(1, REMOVING), row(2, REMOVING)), world.copies.recorded()),
                    () -> assertEquals(List.of(0, 1), List.of(world.failures(1), world.failures(2))),
                    () -> assertEquals(List.of(removalFailed(2, STILL_PUBLIC)), lines(Level.ERROR)));
        }
    }

    /**
     * Spec 5.7: all calls of a delivery share 8 seconds, so a slow store never carries it past the time the outbox gives.
     * The purge here gets what the delete left.
     */
    @Test
    void remove_slowDelete_restForThePurgeNextCallNotMade() {
        World purgeEndsWell = new World();
        purgeEndsWell.leaving(1);
        purgeEndsWell.store.before = call -> purgeEndsWell.pass(Duration.ofMillis(7_500));
        purgeEndsWell.host.before = call -> purgeEndsWell.pass(Duration.ofMillis(500));
        assertEquals(STILL_PUBLIC, purgeEndsWell.failsWith());

        World purgeFails = new World();
        purgeFails.leaving(1);
        purgeFails.store.before = call -> purgeFails.pass(Duration.ofMillis(7_500));
        purgeFails.host.before = call -> {
            purgeFails.pass(Duration.ofMillis(500));
            hostOut();
        };
        assertEquals(PURGE_FAILED, purgeFails.failsWith());

        World nothingLeftForThePurge = new World();
        nothingLeftForThePurge.leaving(1);
        nothingLeftForThePurge.store.before = call -> nothingLeftForThePurge.pass(ALL_THE_TIME);
        assertEquals(PURGE_FAILED, nothingLeftForThePurge.failsWith());

        assertAll(
                () -> assertEquals(List.of(Duration.ofMillis(500)), purgeEndsWell.host.given(), "the purge alone"),
                () -> assertEquals(List.of(Duration.ofMillis(500)), purgeFails.host.given(), "the purge alone"),
                () -> assertEquals(List.of(), nothingLeftForThePurge.host.given()),
                () -> assertEquals(List.of(row(1, REMOVING)), purgeEndsWell.copies.recorded()),
                () -> assertEquals(List.of(row(1, REMOVING)), purgeFails.copies.recorded()),
                () -> assertEquals(List.of(row(1, REMOVING)), nothingLeftForThePurge.copies.recorded()));
    }

    /** ADR-013 amendment, point 3: a write whose answer was lost may still land there, so the worker comes twice. */
    @Test
    void remove_attemptsNeverLive_leftToTheWorker() {
        World world = new World();
        world.copies.copies.beginRemoval(world.copies.copying(1, 1, NOW.plusSeconds(120)), NOW, null);
        world.copies.calls.clear();

        world.service.removeCopies(LISTING);

        assertEquals(List.of(), world.copies.calls);
        assertEquals(REMOVING, world.record(1).copy().state());
    }

    /** No connection is held while a store or the image host answers, in a delivery that ends well or badly. */
    @Test
    void remove_noTransactionDuringTheCalls() {
        for (Consumer<World> ending : List.<Consumer<World>>of(world -> world.service.removeCopies(LISTING), world -> {
            world.host.answers.put(keysOf(1).getFirst(), 200);
            world.fails();
        })) {
            World world = new World();
            world.leaving(1);

            ending.accept(world);

            List<String> kinds = world.copies.calls.stream().map(call -> call.split(" ")[0]).toList();
            assertEquals(List.of("delete", "purge", "ask", "begin"), kinds.subList(0, 4));
            assertEquals("commit", kinds.getLast());
            assertEquals(1, kinds.stream().filter("begin"::equals).count());
        }
    }

    /** Spec 5.13: a photo's id and a fixed code, whatever the store said. */
    @Test
    void failedRemoval_logNamesNoKey() {
        World world = new World();
        world.leaving(1);
        world.store.before = call -> {
            throw new IllegalStateException("no answer for " + keysOf(1));
        };

        PhotoRemovalFailedException thrown = world.fails();

        assertAll(
                () -> assertEquals(List.of(removalFailed(1, UNEXPECTED)), lines(Level.ERROR)),
                () -> assertEquals(1, log.list.size()),
                () -> assertNull(log.list.getFirst().getThrowableProxy()),
                () -> assertNull(thrown.getCause()),
                () -> assertFalse(thrown.toString().contains(ReadyPhotos.imageId(1)), thrown::toString),
                () -> assertEquals(1, world.failures(1)));
    }

    private static List<String> keysOf(int... numbers) {
        return IntStream.of(numbers).boxed().flatMap(number -> PhotoCopy.keysOf(ReadyPhotos.imageId(number)).stream())
                .toList();
    }

    private static void storeOut() {
        throw new PhotoStoreUnavailableException(null);
    }

    private static void hostOut() {
        throw new ImageHostUnavailableException();
    }

    private static String removalFailed(int number, PhotoCopyErrorCode code) {
        return "LISTING_PHOTO_COPY_REMOVAL_FAILED photoId=" + ReadyPhotos.photoId(number) + " code=" + code;
    }

    private List<String> lines(Level level) {
        return log.list.stream().filter(event -> event.getLevel() == level).map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    /** The removal over the copies of one listing, with the clocks, the store and the image host of a test. */
    private static final class World {

        private final PhotoCopyWorld copies = new PhotoCopyWorld();
        private final RecordingPublicPhotoStore store = new RecordingPublicPhotoStore(copies.calls);
        private final RecordingImageHostPort host = new RecordingImageHostPort(copies.calls);
        private final ListingPhotoRemovalService service;
        /** Any value may be the first one of such a clock, a negative one too. */
        private long nanos = Long.MAX_VALUE - 1_000;

        private World() {
            NoDatabaseTransactions transactions = new NoDatabaseTransactions() {
                @Override
                protected void doBegin(Object transaction, TransactionDefinition definition) {
                    copies.calls.add("begin");
                    super.doBegin(transaction, definition);
                }

                @Override
                protected void doCommit(DefaultTransactionStatus status) {
                    copies.calls.add("commit");
                    super.doCommit(status);
                }
            };
            service = new ListingPhotoRemovalService(copies.copies, store, host, copies.outbox,
                    new TransactionTemplate(transactions), () -> NOW, () -> nanos);
        }

        private void pass(Duration time) {
            nanos += time.toNanos();
        }

        /** The two objects of a copy, which nothing else says anything about. */
        private void stored(int number) {
            keysOf(number).forEach(key -> store.objects.put(key, new byte[1]));
        }

        /** A copy that was public and is being removed; the one with the lowest number for the longest time. */
        private void leaving(int number) {
            Instant live = NOW.minusSeconds(3_600);
            stored(number);
            copies.copies.put(new PhotoCopy(ReadyPhotos.imageId(number), ReadyPhotos.photoId(number), LISTING,
                    PhotoCopyState.REMOVING, 1, live, "lease-" + number, live.plusSeconds(120), live,
                    NOW.minusSeconds(100 - number), null, 0), null);
        }

        private Stored record(int number) {
            return copies.copies.stored(ReadyPhotos.imageId(number));
        }

        private int failures(int number) {
            return record(number).copy().removalFailures();
        }

        private PhotoRemovalFailedException fails() {
            return assertThrows(PhotoRemovalFailedException.class, () -> service.removeCopies(LISTING));
        }

        /** The code in the fixed text of the failure, checked against the one kept with the first copy it concerns. */
        private PhotoCopyErrorCode failsWith() {
            String message = fails().getMessage();
            PhotoCopyErrorCode code = PhotoCopyErrorCode.valueOf(message.substring(message.lastIndexOf(' ') + 1));
            assertEquals(1, copies.copies.stored().stream().filter(row -> row.codeOrNull() == code)
                    .count(), "copies with the code");
            return code;
        }
    }
}
