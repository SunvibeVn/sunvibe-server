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
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.application.shared.PublicPhotoSweepTimes;
import vn.sunvibe.listing.core.application.shared.external.imagehost.ImageHostUnavailableException;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository.Source;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoCopyRepository.Failure;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoCopyRepository.Stored;
import vn.sunvibe.listing.core.testsupport.NoDatabaseTransactions;
import vn.sunvibe.listing.core.testsupport.NoLockWaits;
import vn.sunvibe.listing.core.testsupport.ReadyPhotos;
import vn.sunvibe.listing.core.testsupport.RecordingImageHostPort;
import vn.sunvibe.listing.core.testsupport.RecordingPublicPhotoStore;
import vn.sunvibe.listing.core.testsupport.StubPhotoVariantReadPort;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.shared.outbox.ListingChangedEvent;
import vn.sunvibe.shared.transaction.CommandTransaction;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.LISTING;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.NOW;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.ON;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.SWITCHED_OFF;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.drawn;
import static vn.sunvibe.listing.core.application.service.PhotoCopyWorld.row;
import static vn.sunvibe.media.common.VariantKind.PREVIEW;
import static vn.sunvibe.media.common.VariantKind.THUMBNAIL;

/**
 * The worker of the public photo copies (listing-publish E06-S14 spec 3.4, 3.5, 5.4, 5.13): what it reads, compares and
 * writes under a lease, what a failure is followed by, and the due work that needs no signal. The doubles of the stores and
 * of the image host refuse a call inside a transaction.
 */
class ListingPhotoCopyServiceTest {

    private static final Duration CALL = Duration.ofSeconds(10);
    private static final Instant LEASE_END = NOW.plusSeconds(120);
    /** The end of the lease, the 10 seconds of a write and a minute. */
    private static final Instant SECOND_PASS = LEASE_END.plusSeconds(70);

    private final Logger logger = (Logger) LoggerFactory.getLogger(ListingPhotoCopyService.class);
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

    /** ADR-013 amendment, point 2: both private files are read and compared before the first public write. */
    @Test
    void copyNext_bothMatch_bothWrittenThenLive() {
        World world = new World();
        world.due(1, 1);

        boolean worked = world.service.copyNext();

        PhotoCopy live = world.copies.copy(ReadyPhotos.imageId(1));
        assertAll(
                () -> assertTrue(worked),
                () -> assertEquals(List.of("claimDue", "read PREVIEW", "read THUMBNAIL", "put PREVIEW", "put THUMBNAIL",
                        "lockRow", "answerUnderShareLock", "review", "findReadyPhotos", "putLive", "linkImages",
                        "findReadyPhotos", "append " + ListingChangedEvent.TYPE), world.copies.calls),
                () -> assertEquals(PhotoCopyState.LIVE, live.state()),
                () -> assertEquals(LEASE_END, live.leaseUntilOrNull()),
                () -> assertEquals(Set.copyOf(PhotoCopy.keysOf(live.imageId())), world.store.objects.keySet()),
                () -> assertArrayEquals(ReadyPhotos.file(1, PREVIEW), world.stored(1, PREVIEW)),
                () -> assertArrayEquals(ReadyPhotos.file(1, THUMBNAIL), world.stored(1, THUMBNAIL)),
                () -> assertEquals(List.of(CALL, CALL), world.store.given()),
                () -> assertEquals(List.of(), log.list));
    }

    /** ADR-013 amendment, point 7: with publication off no attempt starts, though one is due. */
    @Test
    void copyNext_publicationOff_noClaim() {
        World world = new World(SWITCHED_OFF);
        world.due(1, 1);

        assertFalse(world.service.copyNext());
        assertEquals(List.of(), world.copies.calls);
    }

    @Test
    void copyNext_nothingDue_false() {
        World world = new World();
        world.due(1, 1);
        world.time = NOW.minusSeconds(1);

        assertFalse(world.service.copyNext());
        assertEquals(List.of("claimDue"), world.copies.calls);
    }

    /** Spec 3.4: a file that is not the one its row describes never becomes public, and asking again changes nothing. */
    @Test
    void copyNext_eachBadSource_noWriteFailedAtOnce() {
        Map<String, BiConsumer<World, VariantKind>> missing = Map.of(
                "no row", (world, kind) -> world.copies.sources.put(ReadyPhotos.photoId(1),
                        world.copies.copies.findSources(ReadyPhotos.photoId(1)).stream()
                                .filter(source -> source.kind() != kind).toList()),
                "no object", (world, kind) -> world.files.remove(ReadyPhotos.photoId(1), kind));
        Map<String, BiConsumer<World, VariantKind>> different = Map.of(
                "shorter", (world, kind) -> world.file(kind, content -> Arrays.copyOf(content, content.length - 1)),
                "longer", (world, kind) -> world.file(kind, content -> Arrays.copyOf(content, content.length + 1)),
                "changed", (world, kind) -> world.file(kind, content -> {
                    content[7]++;
                    return content;
                }),
                "a row above the limit of its size", World::tooLarge);
        Map<String, Object> found = new LinkedHashMap<>();
        Map<String, Object> expected = new LinkedHashMap<>();
        for (VariantKind kind : List.of(PREVIEW, THUMBNAIL)) {
            Map.of(PhotoCopyErrorCode.SOURCE_MISSING, missing, PhotoCopyErrorCode.SOURCE_DIFFERS, different)
                    .forEach((code, sources) -> sources.forEach((name, spoil) -> {
                        World world = new World();
                        world.due(1, 1);
                        spoil.accept(world, kind);
                        world.service.copyNext();
                        found.put(kind + ", " + name, List.of(world.puts(), world.copies.recorded(),
                                world.copies.copies.failures()));
                        expected.put(kind + ", " + name, List.of(List.of(), List.of(row(1, PhotoCopyState.REMOVING)),
                                Map.of(ReadyPhotos.photoId(1), new Failure(LISTING, code, 1, NOW))));
                    }));
        }

        assertAll(
                () -> assertEquals(12, found.size()),
                () -> assertEquals(expected, found));
    }

    /** Spec 3.4: whatever may be over at the next try is tried again, under a new name after 30 seconds. */
    @Test
    void copyNext_eachRetriedFailure_nextAttemptNewId() {
        Map<String, Consumer<World>> failures = new LinkedHashMap<>();
        failures.put("SOURCE_UNAVAILABLE at the first read", world -> world.files.before = kind -> storeOut(kind == PREVIEW));
        failures.put("SOURCE_UNAVAILABLE at the second", world -> world.files.before = kind -> storeOut(kind == THUMBNAIL));
        failures.put("PUBLIC_STORE_UNAVAILABLE at the first put", world -> world.store.before =
                call -> storeOut(call.equals("put PREVIEW")));
        failures.put("PUBLIC_STORE_UNAVAILABLE at the second", world -> world.store.before =
                call -> storeOut(call.equals("put THUMBNAIL")));
        failures.put("PUBLIC_KEY_TAKEN at the first put", world -> world.store.objects.put(
                PhotoCopy.keyOf(ReadyPhotos.imageId(1), PREVIEW), new byte[1]));
        failures.put("PUBLIC_KEY_TAKEN at the second", world -> world.store.objects.put(
                PhotoCopy.keyOf(ReadyPhotos.imageId(1), THUMBNAIL), new byte[1]));
        failures.put("LISTING_BUSY in the step to live", world -> world.copies.whileRowLocks = () -> {
            world.copies.whileRowLocks = () -> {
            };
            throw new PessimisticLockingFailureException("the row is held");
        });
        failures.put("UNEXPECTED in the step to live", world -> world.copies.whileAgreementLocks = () -> {
            throw new IllegalStateException("something else");
        });
        failures.put("UNEXPECTED at a read", world -> world.files.before = kind -> {
            throw new IllegalArgumentException("something else");
        });
        Map<String, Object> found = new LinkedHashMap<>();
        Map<String, Object> expected = new LinkedHashMap<>();
        failures.forEach((name, fail) -> {
            World world = new World();
            world.due(1, 1);
            fail.accept(world);
            log.list.clear();
            boolean worked = world.service.copyNext();
            String code = name.substring(0, name.indexOf(' '));
            PhotoCopy next = world.copies.copy(drawn(1));
            found.put(name, List.of(worked, world.copies.recorded(),
                    world.copies.copies.stored(ReadyPhotos.imageId(1)).codeOrNull().name(), next.attemptNo(),
                    next.dueAt(), world.copies.copies.failures(), lines(Level.WARN).contains(attemptFailed(1, code, 1))));
            expected.put(name, List.of(true, List.of(row(1, PhotoCopyState.REMOVING), row(1, PhotoCopyState.COPYING)),
                    code, 2, NOW.plusSeconds(30), Map.of(), true));
        });

        assertEquals(expected, found);
    }

    @Test
    void copyNext_sixthFailure_photoFailed() {
        World world = new World();
        world.due(1, 6);
        world.store.before = call -> storeOut(true);

        world.service.copyNext();

        assertAll(
                () -> assertEquals(List.of(row(1, PhotoCopyState.REMOVING)), world.copies.recorded()),
                () -> assertEquals(Map.of(ReadyPhotos.photoId(1), new Failure(LISTING,
                        PhotoCopyErrorCode.PUBLIC_STORE_UNAVAILABLE, 6, NOW)), world.copies.copies.failures()));
    }

    /** Each write needs its whole 10 seconds inside the lease; one that has exactly them is made. */
    @Test
    void copyNext_leaseTooShortForAWrite_noPut() {
        World slowRead = new World();
        slowRead.due(1, 1);
        slowRead.files.before = kind -> slowRead.time = LEASE_END.minus(CALL).plusMillis(1);
        slowRead.service.copyNext();
        World slowWrite = new World();
        slowWrite.due(1, 1);
        slowWrite.files.before = kind -> slowWrite.time = LEASE_END.minus(CALL);
        slowWrite.store.before = call -> slowWrite.time = slowWrite.time.plusMillis(1);
        slowWrite.service.copyNext();

        assertAll(
                () -> assertEquals(List.of(), slowRead.puts()),
                () -> assertEquals(List.of("put PREVIEW"), slowWrite.puts()),
                () -> assertEquals(PhotoCopyErrorCode.LEASE_ENDED,
                        slowRead.copies.copies.stored(ReadyPhotos.imageId(1)).codeOrNull()),
                () -> assertEquals(2, slowRead.copies.copy(drawn(1)).attemptNo()),
                () -> assertEquals(2, slowWrite.copies.copy(drawn(1)).attemptNo()));
    }

    /** Spec 5.4: when the failure cannot be recorded, nothing is lost: the lease ends, and the due work takes it up. */
    @Test
    void copyNext_failurePathBusy_leftToItsLease() {
        World world = new World();
        world.due(1, 1);
        world.copies.whileRowLocks = () -> {
            throw new PessimisticLockingFailureException("the row is held");
        };

        boolean worked = world.service.copyNext();
        PhotoCopy held = world.copies.copy(ReadyPhotos.imageId(1));
        world.copies.whileRowLocks = () -> {
        };
        world.time = LEASE_END.minusMillis(1);
        world.service.runDueWork();
        List<String> beforeItsEnd = world.copies.recorded();
        world.time = LEASE_END;
        world.service.runDueWork();

        assertAll(
                () -> assertTrue(worked),
                () -> assertEquals(PhotoCopyState.COPYING, held.state()),
                () -> assertEquals(List.of(row(1, PhotoCopyState.COPYING)), beforeItsEnd),
                () -> assertEquals(List.of(row(1, PhotoCopyState.REMOVING), row(1, PhotoCopyState.COPYING)),
                        world.copies.recorded()),
                () -> assertEquals(PhotoCopyErrorCode.LEASE_ENDED,
                        world.copies.copies.stored(ReadyPhotos.imageId(1)).codeOrNull()),
                () -> assertEquals(2, world.copies.copy(drawn(1)).attemptNo()));
    }

    /** Spec 3.4: the process died. The next attempt counts against the six, and no new signal is needed. */
    @Test
    void dueWork_leaseEnded_nextAttemptWithoutSignal() {
        World world = new World();
        world.shown(1);
        world.shown(2);
        world.copies.copying(1, 1, NOW);
        world.copies.copying(2, 6, NOW);

        world.service.runDueWork();

        assertAll(
                () -> assertEquals(List.of(row(1, PhotoCopyState.REMOVING), row(2, PhotoCopyState.REMOVING),
                        row(1, PhotoCopyState.COPYING)), world.copies.recorded()),
                () -> assertEquals(2, world.copies.copy(drawn(1)).attemptNo()),
                () -> assertEquals(Map.of(ReadyPhotos.photoId(2), new Failure(LISTING, PhotoCopyErrorCode.LEASE_ENDED, 6,
                        NOW)), world.copies.copies.failures()),
                () -> assertEquals(List.of(attemptFailed(1, "LEASE_ENDED", 1), attemptFailed(2, "LEASE_ENDED", 6)),
                        lines(Level.WARN)));
    }

    /**
     * ADR-013 amendment, point 3: at once, and again when no write of the attempt can land any more: 70 seconds after the
     * end of its lease, or after its removal began when nobody had claimed it.
     */
    @Test
    void dueWork_firstPass_bothDeletedAndPurged() {
        World world = new World();
        world.leaving(1, LEASE_END);
        world.neverClaimed(2);
        List<String> first = PhotoCopy.keysOf(ReadyPhotos.imageId(1));
        List<String> second = PhotoCopy.keysOf(ReadyPhotos.imageId(2));
        world.store.objects.put(first.getFirst(), new byte[1]);
        world.copies.calls.clear();

        world.service.runDueWork();

        assertAll(
                () -> assertEquals(List.of("delete " + first, "purge " + first, "recordFirstPass", "delete " + second,
                        "purge " + second, "recordFirstPass"), world.copies.calls),
                () -> assertEquals(Set.of(), world.store.objects.keySet()),
                () -> assertEquals(List.of(CALL, CALL), world.store.given()),
                () -> assertEquals(List.of(CALL, CALL), world.host.given()),
                () -> assertEquals(List.of(PhotoCopyState.REMOVING, NOW, SECOND_PASS), world.pass(1)),
                () -> assertEquals(List.of(PhotoCopyState.REMOVING, NOW, NOW.plusSeconds(70)), world.pass(2)),
                () -> assertEquals(List.of(), log.list));
    }

    /** ADR-012 decision 6: an address counts as gone when it answers 404, and by nothing else. */
    @Test
    void dueWork_secondPass_goneOnlyAfterTwo404() {
        List<String> keys = PhotoCopy.keysOf(ReadyPhotos.imageId(1));
        for (String answering : keys) {
            for (int status : new int[] {200, 0, 301, 403, 500}) {
                World world = new World();
                world.leaving(1, LEASE_END);
                world.service.runDueWork();
                world.host.answers.put(answering, status);
                world.time = SECOND_PASS;
                world.copies.calls.clear();
                world.service.runDueWork();
                Stored open = world.copies.copies.stored(ReadyPhotos.imageId(1));
                List<String> calls = List.copyOf(world.copies.calls);
                world.host.answers.clear();
                world.time = SECOND_PASS.plusSeconds(60);
                world.service.runDueWork();
                Stored closed = world.copies.copies.stored(ReadyPhotos.imageId(1));

                assertAll("an address that answers " + status,
                        () -> assertEquals(List.of("delete " + keys, "purge " + keys, "ask " + keys, "postponePass"),
                                calls),
                        () -> assertEquals(PhotoCopyState.REMOVING, open.copy().state()),
                        () -> assertEquals(PhotoCopyErrorCode.STILL_PUBLIC, open.codeOrNull()),
                        () -> assertEquals(SECOND_PASS.plusSeconds(60), open.passDueAtOrNull()),
                        () -> assertEquals(PhotoCopyState.GONE, closed.copy().state()),
                        () -> assertEquals(SECOND_PASS.plusSeconds(60), closed.goneAtOrNull()));
            }
        }
    }

    /** Spec 5.4: a pass stops at the call that fails and is made again after a minute; the next copy's is made all the same. */
    @Test
    void dueWork_eachCallFails_dueAgainAfterAMinute() {
        List<String> keys = PhotoCopy.keysOf(ReadyPhotos.imageId(1));
        Map<String, Consumer<World>> calls = new LinkedHashMap<>();
        calls.put("PUBLIC_STORE_UNAVAILABLE", world -> world.store.before = call -> storeOut(call.equals("delete " + keys)));
        calls.put("PURGE_FAILED", world -> world.host.before = call -> hostOut(call.equals("purge " + keys)));
        calls.put("STILL_PUBLIC", world -> world.host.before = call -> hostOut(call.equals("ask " + keys)));
        calls.put("UNEXPECTED", world -> world.host.before = call -> {
            if (call.equals("purge " + keys)) {
                throw new IllegalStateException("something else");
            }
        });
        for (boolean secondPass : new boolean[] {false, true}) {
            calls.forEach((code, fail) -> {
                if (!secondPass && code.equals("STILL_PUBLIC")) {
                    return;
                }
                World world = new World();
                world.leaving(1, LEASE_END);
                world.leaving(2, LEASE_END);
                if (secondPass) {
                    world.service.runDueWork();
                    world.time = SECOND_PASS;
                }
                fail.accept(world);
                Instant at = world.time;
                world.service.runDueWork();
                Stored failed = world.copies.copies.stored(ReadyPhotos.imageId(1));
                world.store.before = call -> {
                };
                world.host.before = call -> {
                };
                world.time = at.plusSeconds(60);
                world.service.runDueWork();

                assertAll(code + (secondPass ? " in the second pass" : " in the first pass"),
                        () -> assertEquals(code, failed.codeOrNull().name()),
                        () -> assertEquals(at.plusSeconds(60), failed.passDueAtOrNull()),
                        () -> assertEquals(1, failed.copy().removalFailures()),
                        () -> assertEquals(secondPass, failed.copy().firstPassAtOrNull() != null),
                        () -> assertEquals(secondPass ? PhotoCopyState.GONE : PhotoCopyState.REMOVING,
                                world.copies.copy(ReadyPhotos.imageId(2)).state()),
                        () -> assertEquals(secondPass ? PhotoCopyState.GONE : PhotoCopyState.REMOVING,
                                world.copies.copy(ReadyPhotos.imageId(1)).state()),
                        () -> assertEquals(secondPass ? NOW : at.plusSeconds(60),
                                world.copies.copy(ReadyPhotos.imageId(1)).firstPassAtOrNull()));
            });
        }
    }

    @Test
    void dueWork_passBeforeItsTime_notMade() {
        World world = new World();
        world.leaving(1, LEASE_END);
        world.service.runDueWork();
        world.copies.calls.clear();

        world.time = SECOND_PASS.minusMillis(1);
        world.service.runDueWork();

        assertEquals(List.of(), world.copies.calls);
    }

    /** ADR-013 amendment, point 7: a removal goes on whatever the switch says, and nothing new begins. */
    @Test
    void dueWork_publicationOff_passesStillRun() {
        World world = new World(SWITCHED_OFF);
        world.shown(1);
        world.shown(2);
        world.leaving(1, LEASE_END);
        world.copies.copying(2, 1, NOW);

        world.service.runDueWork();
        world.time = SECOND_PASS;
        world.service.runDueWork();

        assertEquals(List.of(row(1, PhotoCopyState.GONE), row(2, PhotoCopyState.GONE)), world.copies.recorded());
    }

    /** One slow store never fills a turn without an end: at most 50 of each kind. */
    @Test
    void dueWork_moreThan50_restInTheNextTurn() {
        World world = new World();
        for (int number = 1; number <= 51; number++) {
            // the last attempt: no next one, so nothing else touches the listing's other copies
            world.copies.copying(number, 6, NOW.minusSeconds(100 - number));
        }

        world.service.runDueWork();
        List<String> first = world.copies.recorded();
        List<Object> lastPass = world.pass(50);
        world.service.runDueWork();

        assertAll(
                () -> assertEquals(50, first.stream().filter(copy -> copy.endsWith("REMOVING")).count()),
                () -> assertEquals(row(51, PhotoCopyState.COPYING), first.getLast()),
                () -> assertEquals(NOW, lastPass.get(1)),
                () -> assertEquals(row(51, PhotoCopyState.REMOVING), world.copies.recorded().getLast()));
    }

    /** At the shutdown the thread is interrupted: no pass after that one, so none fails for it. */
    @Test
    void dueWork_interrupted_restLeftToTheNextTurn() {
        World world = new World();
        world.leaving(1, LEASE_END);
        world.leaving(2, LEASE_END);
        world.host.before = call -> {
            Thread.currentThread().interrupt();
            hostOut(true);
        };

        world.service.runDueWork();

        assertTrue(Thread.interrupted());
        assertAll(
                () -> assertEquals(PhotoCopyErrorCode.PURGE_FAILED,
                        world.copies.copies.stored(ReadyPhotos.imageId(1)).codeOrNull()),
                () -> assertEquals(NOW, world.copies.copies.stored(ReadyPhotos.imageId(2)).passDueAtOrNull()),
                () -> assertEquals(1, world.store.given().size()));
    }

    /** Spec 5.4: one line a cause and a minute, however many photos failed, and none when no more did. */
    @Test
    void dueWork_failedPhotos_oneErrorPerCauseAMinute() {
        World world = new World();
        for (int number = 1; number <= 4; number++) {
            world.due(number, 1);
            world.files.remove(ReadyPhotos.photoId(number), PREVIEW);
        }
        world.files.file(ReadyPhotos.photoId(3), PREVIEW, new byte[1]);
        world.service.copyNext();
        world.service.copyNext();
        world.service.copyNext();
        world.service.runDueWork();
        List<String> first = lines(Level.ERROR);
        world.service.copyNext();
        world.time = NOW.plusSeconds(59);
        world.service.runDueWork();
        List<String> withinTheMinute = lines(Level.ERROR);
        world.time = NOW.plusSeconds(60);
        world.service.runDueWork();
        List<String> afterAMinute = lines(Level.ERROR);
        world.time = NOW.plusSeconds(120);
        world.service.runDueWork();

        assertAll(
                () -> assertEquals(List.of(photosFailed("SOURCE_MISSING", 2, 1), photosFailed("SOURCE_DIFFERS", 1, 3)),
                        first),
                () -> assertEquals(first, withinTheMinute),
                () -> assertEquals(photosFailed("SOURCE_MISSING", 1, 4), afterAMinute.getLast()),
                () -> assertEquals(3, afterAMinute.size()),
                () -> assertEquals(afterAMinute, lines(Level.ERROR)));
    }

    /** Spec 5.4: a sweep that hangs says nothing, so the loop beside it does. */
    @Test
    void dueWork_noSweepFor2Hours_errorOnceThenHourly() {
        World world = new World();
        Map<String, Integer> found = new LinkedHashMap<>();
        world.dueWorkAt(Duration.ofMinutes(119), found);
        world.dueWorkAt(Duration.ofMinutes(120), found);
        world.dueWorkAt(Duration.ofMinutes(121), found);
        world.dueWorkAt(Duration.ofMinutes(179), found);
        world.dueWorkAt(Duration.ofMinutes(180), found);
        world.sweeps.finished(NOW.plus(Duration.ofMinutes(181)));
        world.dueWorkAt(Duration.ofMinutes(182), found);
        world.dueWorkAt(Duration.ofMinutes(300), found);
        world.dueWorkAt(Duration.ofMinutes(301), found);

        assertAll(
                () -> assertEquals(Map.of("PT1H59M", 0, "PT2H", 1, "PT2H1M", 1, "PT2H59M", 1, "PT3H", 2, "PT3H2M", 2,
                        "PT5H", 2, "PT5H1M", 3), found),
                () -> assertEquals(List.of("LISTING_PUBLIC_PHOTO_SWEEP_OVERDUE"),
                        lines(Level.ERROR).stream().distinct().toList()));
    }

    /** Spec 5.13: a photo's id and a fixed code; the first failure of a removal alerts, the later ones do not. */
    @Test
    void failedCopy_logNamesNoKey() {
        World world = new World();
        world.due(1, 1);
        world.store.before = call -> storeOut(call.equals("put THUMBNAIL"));
        world.service.copyNext();
        world.due(2, 1);
        world.files.before = kind -> {
            throw new IllegalStateException(ReadyPhotos.imageId(2) + " " + World.token(2));
        };
        world.service.copyNext();
        world.host.before = call -> hostOut(true);
        world.service.runDueWork();
        List<String> errors = lines(Level.ERROR);
        world.time = NOW.plusSeconds(60);
        world.service.runDueWork();

        List<String> secrets = Stream.of(1, 2).flatMap(number -> Stream.of(ReadyPhotos.imageId(number), drawn(number),
                World.token(number), ReadyPhotos.sha256(ReadyPhotos.file(number, PREVIEW)),
                ReadyPhotos.sha256(ReadyPhotos.file(number, THUMBNAIL)))).toList();
        assertAll(
                () -> assertTrue(lines(Level.WARN).containsAll(List.of(attemptFailed(1, "PUBLIC_STORE_UNAVAILABLE", 1),
                        attemptFailed(2, "UNEXPECTED", 1), removalFailed(1), removalFailed(2))), lines(Level.WARN)::toString),
                () -> assertEquals(List.of(removalFailed(1), removalFailed(2)), errors),
                () -> assertEquals(errors, lines(Level.ERROR)),
                () -> assertEquals(List.of(), log.list.stream().filter(event -> secrets.stream()
                        .anyMatch(event.getFormattedMessage()::contains)).map(ILoggingEvent::getFormattedMessage).toList()),
                () -> assertEquals(List.of(), log.list.stream().filter(event -> event.getThrowableProxy() != null)
                        .toList()));
    }

    private static void storeOut(boolean now) {
        if (now) {
            throw new PhotoStoreUnavailableException(null);
        }
    }

    private static void hostOut(boolean now) {
        if (now) {
            throw new ImageHostUnavailableException();
        }
    }

    private static String attemptFailed(int number, String code, int attempt) {
        return "LISTING_PHOTO_COPY_ATTEMPT_FAILED photoId=" + ReadyPhotos.photoId(number) + " code=" + code + " attempt="
                + attempt;
    }

    private static String photosFailed(String code, int photos, int first) {
        return "LISTING_PHOTO_COPIES_FAILED code=" + code + " photos=" + photos + " firstPhotoId="
                + ReadyPhotos.photoId(first);
    }

    private static String removalFailed(int number) {
        return "LISTING_PHOTO_COPY_REMOVAL_FAILED photoId=" + ReadyPhotos.photoId(number) + " code=PURGE_FAILED";
    }

    private List<String> lines(Level level) {
        return log.list.stream().filter(event -> event.getLevel() == level).map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    /** The worker over one shown listing, with the clock, the stores and the image host of a test. */
    private final class World {

        private final PhotoCopyWorld copies = new PhotoCopyWorld();
        private final StubPhotoVariantReadPort files = new StubPhotoVariantReadPort(copies.calls);
        private final RecordingPublicPhotoStore store = new RecordingPublicPhotoStore(copies.calls);
        private final RecordingImageHostPort host = new RecordingImageHostPort(copies.calls);
        private final PublicPhotoSweepTimes sweeps = new PublicPhotoSweepTimes(NOW);
        private final ListingPhotoCopyService service;
        private Instant time = NOW;
        private int tokens;

        private World() {
            this(ON);
        }

        private World(PhotoPublicationSettings settings) {
            CommandTransaction commands = new CommandTransaction(new NoLockWaits() {
                @Override
                public boolean isWaitEnded(RuntimeException failure) {
                    return failure instanceof PessimisticLockingFailureException;
                }
            }, new NoDatabaseTransactions());
            service = new ListingPhotoCopyService(copies.copies, copies.steps(settings), settings, files, store, store,
                    host, sweeps, () -> token(++tokens), new TransactionTemplate(new NoDatabaseTransactions()), commands,
                    () -> time);
        }

        private static String token(int number) {
            return "lease-token-" + number;
        }

        /** A photo of the live revision with both its private files. */
        private void shown(int number) {
            copies.ready.in(1, number, SpaceLabel.BEDROOM, number == 1);
            for (VariantKind kind : List.of(PREVIEW, THUMBNAIL)) {
                files.file(ReadyPhotos.photoId(number), kind, ReadyPhotos.file(number, kind));
            }
        }

        /** {@link #shown} with an attempt that is due. */
        private void due(int number, int attemptNo) {
            shown(number);
            copies.copies.insertAttempt(ReadyPhotos.imageId(number), ReadyPhotos.photoId(number), LISTING, attemptNo, NOW,
                    NOW);
            copies.calls.clear();
        }

        /** A claimed attempt that was abandoned now: its first pass is due. */
        private void leaving(int number, Instant leaseUntil) {
            copies.copies.beginRemoval(copies.copying(number, 1, leaseUntil), NOW, null);
        }

        private void neverClaimed(int number) {
            copies.copies.insertAttempt(ReadyPhotos.imageId(number), ReadyPhotos.photoId(number), LISTING, 1, NOW, NOW);
            copies.copies.beginRemoval(copies.copy(ReadyPhotos.imageId(number)), NOW, null);
        }

        private void file(VariantKind kind, UnaryOperator<byte[]> change) {
            files.file(ReadyPhotos.photoId(1), kind, change.apply(ReadyPhotos.file(1, kind)));
        }

        /** The row and the file agree, and both are one byte longer than a file of that size may be. */
        private void tooLarge(VariantKind kind) {
            byte[] content = new byte[Math.toIntExact(kind.maxBytes()) + 1];
            files.file(ReadyPhotos.photoId(1), kind, content);
            copies.sources.put(ReadyPhotos.photoId(1), copies.copies.findSources(ReadyPhotos.photoId(1)).stream()
                    .map(source -> source.kind() == kind
                            ? new Source(kind, 1, content.length, ReadyPhotos.sha256(content)) : source).toList());
        }

        private List<String> puts() {
            return copies.calls.stream().filter(call -> call.startsWith("put ")).toList();
        }

        private byte[] stored(int number, VariantKind kind) {
            return store.objects.get(PhotoCopy.keyOf(ReadyPhotos.imageId(number), kind));
        }

        /** The state, the time of the first pass and when the next one is due. */
        private List<Object> pass(int number) {
            Stored stored = copies.copies.stored(ReadyPhotos.imageId(number));
            List<Object> pass = new ArrayList<>();
            pass.add(stored.copy().state());
            pass.add(stored.copy().firstPassAtOrNull());
            pass.add(stored.passDueAtOrNull());
            return pass;
        }

        /** The due work at the time after the start, and how many lines about the sweep there are then. */
        private void dueWorkAt(Duration afterStart, Map<String, Integer> found) {
            time = NOW.plus(afterStart);
            service.runDueWork();
            found.put(afterStart.toString(), lines(Level.ERROR).size());
        }
    }
}
