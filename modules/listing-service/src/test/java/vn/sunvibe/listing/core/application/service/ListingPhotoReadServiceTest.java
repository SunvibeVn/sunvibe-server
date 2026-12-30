package vn.sunvibe.listing.core.application.service;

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
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException.Reason;
import vn.sunvibe.listing.core.application.exception.PhotoRateLimitedException;
import vn.sunvibe.listing.core.application.exception.PhotoServerBusyException;
import vn.sunvibe.listing.core.application.exception.PhotoVariantUnknownException;
import vn.sunvibe.listing.core.application.query.PhotoReadView;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.application.shared.PhotoReadSlots;
import vn.sunvibe.listing.core.application.shared.PhotoReadSlots.Slot;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhotoVariant;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoReadCountRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryMediaStore;
import vn.sunvibe.listing.core.testsupport.NoDatabaseTransactions;
import vn.sunvibe.listing.core.testsupport.OneInstant;
import vn.sunvibe.listing.core.testsupport.ProbedIntake;
import vn.sunvibe.listing.core.testsupport.RecordingListingPhotoStorePort;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.media.common.VariantKind;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.LISTING;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.OTHER_LISTING;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.OTHER_SALE;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.SALE;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.SALE_VIEWER;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.awaiting;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.finished;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.listing;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.member;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.photoId;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.received;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.receivedElsewhere;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.removedMember;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.settings;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.standing;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.draft;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.withStatus;

/**
 * The staff read of a photo's image (ADR-011 decision 2; listing-publish E06-S13 spec 4.2, 5.6; S13-AC-7, AC-8), with
 * fakes and a clock of the test: who may read which photo, the order of the refusals, the budget of the hour, and that a
 * read gives back its place on every way out.
 */
class ListingPhotoReadServiceTest {

    private static final Instant HOUR = Instant.parse("2026-12-22T08:00:00Z");
    /** 754.5 seconds before the next hour. */
    private static final Instant NOW = Instant.parse("2026-12-22T08:47:25.500Z");
    private static final Instant CREATED = NOW.minus(Duration.ofDays(1));
    private static final String MALFORMED = "not-an-id";
    private static final String PHOTO = photoId(1);
    /** Reads of a user in an hour, per image (spec 3.8). */
    private static final Map<VariantKind, Integer> BUDGETS = Map.of(VariantKind.FULL, 600, VariantKind.PREVIEW, 1_200,
            VariantKind.THUMBNAIL, 6_000);

    private final InMemoryListingRepository listings = new InMemoryListingRepository();
    private final InMemoryListingPhotoRepository photos = new InMemoryListingPhotoRepository();
    private final StubAdvertisingRightPort rights = new StubAdvertisingRightPort();
    private final InMemoryListingPhotoReadCountRepository readCounts = new InMemoryListingPhotoReadCountRepository();
    private final PhotoReadSlots slots = new PhotoReadSlots();
    private final RecordingListingPhotoStorePort store = new RecordingListingPhotoStorePort();
    private final ProbedIntake intake = new ProbedIntake(true);
    private final NoDatabaseTransactions transactions = new NoDatabaseTransactions();
    private Instant time = NOW;
    private final ListingPhotoReadService service = serviceWith(settings(false));
    private final Logger logger = (Logger) LoggerFactory.getLogger(ListingPhotoReadService.class);
    private final ListAppender<ILoggingEvent> log = new ListAppender<>();

    @BeforeEach
    void readyPhotoOfTheSalesListing() {
        listings.put(listing(LISTING, ListingState.UNPUBLISHED, draft(1)));
        listings.put(listing(OTHER_LISTING, ListingState.UNPUBLISHED, draft(1)));
        rights.standing(standing(false, SALE));
        ready(received(1, CREATED));
        log.start();
        logger.addAppender(log);
    }

    @AfterEach
    void releaseLog() {
        logger.detachAppender(log);
    }

    /**
     * Spec 4.2 rows 3 to 8: every later check would refuse too, so each answer shows its place; none of them counts a read
     * or asks the store.
     */
    @Test
    void open_eachRefusal_inOrderNothingCounted() {
        useUpEveryBudget();
        List<Slot> salesReads = new ArrayList<>();
        for (int number = 0; number < 6; number++) {
            salesReads.add(slots.take(SALE));
        }
        for (int number = 0; number < 26; number++) {
            slots.take("01READER" + number);
        }
        store.openDown(true);

        notFound(() -> service.open(MALFORMED, PHOTO, "original", SALE_VIEWER));
        notFound(() -> service.open(null, PHOTO, "original", SALE_VIEWER));
        notFound(() -> service.open(LISTING, MALFORMED, "original", SALE_VIEWER));
        notFound(() -> service.open(LISTING, null, "original", SALE_VIEWER));
        for (String word : Arrays.asList("original", "FULL", "Preview", "full ", "", null)) {
            assertThrows(PhotoVariantUnknownException.class, () -> service.open(LISTING, photoId(9), word, OTHER_SALE),
                    String.valueOf(word));
        }
        assertEquals(List.of(), listings.calls(), "rows 3 and 4 read nothing");

        ListingPhoto waiting = stored(awaiting(2, CREATED));
        notFound(() -> service.open(LISTING, waiting.id(), "full", OTHER_SALE));
        for (ListingPhoto notReady : List.of(waiting, stored(received(3, CREATED)),
                stored(finished(4, PhotoStatus.REJECTED, PhotoRejectionReason.ANIMATED, CREATED)),
                stored(finished(5, PhotoStatus.FAILED, null, CREATED)))) {
            refused(Reason.MEDIA_NOT_AVAILABLE, () -> service.open(LISTING, notReady.id(), "full", SALE_VIEWER));
        }

        PhotoRateLimitedException concurrency = assertThrows(PhotoRateLimitedException.class,
                () -> service.open(LISTING, PHOTO, "full", SALE_VIEWER));
        assertEquals("concurrency", concurrency.getField());
        assertEquals(2, concurrency.getRetryAfterSeconds());

        salesReads.getFirst().close();
        slots.take("01LAST");
        assertThrows(PhotoServerBusyException.class, () -> service.open(LISTING, PHOTO, "full", SALE_VIEWER));

        assertEquals(List.of(), readCounts.calls(), "a read refused up to here counts nothing");
        assertEquals(List.of(), store.opens());
    }

    /** listing BR-5, BR-16: the assigned Sale and every reviewer and manager, each image under its stored key. */
    @Test
    void open_eachReaderRole_opened() throws Exception {
        List<ListingViewer> readers = new ArrayList<>(List.of(SALE_VIEWER));
        for (String role : List.of("ROLE_SALE_LEADER", "ROLE_SALES_MANAGER", "ROLE_ADMIN", "ROLE_LISTING_REVIEWER")) {
            readers.add(new ListingViewer("01" + role, Set.of(role)));
        }
        List<String> keys = new ArrayList<>();
        for (ListingViewer reader : readers) {
            for (VariantKind kind : VariantKind.values()) {
                try (PhotoReadView image = open(PHOTO, word(kind), reader)) {
                    byte[] bytes = bytesOf(PHOTO, kind);
                    assertEquals(PHOTO, image.photoId());
                    assertEquals(bytes.length, image.length());
                    assertArrayEquals(bytes, image.content().readAllBytes());
                }
                keys.add(PhotoObjectKeys.variant(PHOTO, 2, kind));
                assertEquals(1, readCounts.reads(reader.userId(), kind.name(), HOUR));
            }
        }
        assertEquals(keys, store.opens(), "the key is that of the attempt whose copies are recorded");
    }

    @Test
    void open_otherListingsPhotoOrRemoved_notFound() {
        ListingPhoto elsewhere = ready(receivedElsewhere(6, CREATED));
        ListingPhoto removed = received(7, CREATED);
        photos.put(removed, removedMember(removed));
        finish(removed);

        notFound(() -> service.open(LISTING, elsewhere.id(), "full", SALE_VIEWER));
        notFound(() -> service.open(LISTING, removed.id(), "full", SALE_VIEWER));
        notFound(() -> service.open(LISTING, photoId(9), "full", SALE_VIEWER));
        notFound(() -> service.open("01JLISTING0000000000000009", PHOTO, "full", SALE_VIEWER));
        notFound(() -> service.open(LISTING, PHOTO, "full", OTHER_SALE));

        assertEquals(List.of(), store.opens());
        assertDoesNotThrow(() -> open(PHOTO, "full", SALE_VIEWER).close());
    }

    /** Spec 4.2: the history's photos stay readable, although a newer revision no longer holds them. */
    @Test
    void open_photoOfAnOldRevision_opened() {
        listings.put(listing(LISTING, ListingState.UNPUBLISHED, withStatus(1, RevisionStatus.CANCELLED), draft(2)));
        ListingPhoto old = ready(received(8, CREATED));
        photos.put(old, new RevisionPhotoEntry(LISTING, 2, old.id(), CREATED, CREATED.plusSeconds(1), SALE));
        finish(old);

        assertDoesNotThrow(() -> open(old.id(), "thumbnail", SALE_VIEWER).close());
    }

    @Test
    void open_budgetUsed_refusedUntilTheNextHour() {
        for (VariantKind kind : VariantKind.values()) {
            time = NOW;
            readCounts.put(SALE, kind.name(), HOUR, BUDGETS.get(kind) - 1);
            open(PHOTO, word(kind), SALE_VIEWER).close();

            // more refusals than a user has places: a refused read keeps none
            for (int refusal = 0; refusal < 7; refusal++) {
                PhotoRateLimitedException refused = assertThrows(PhotoRateLimitedException.class,
                        () -> service.open(LISTING, PHOTO, word(kind), SALE_VIEWER), kind.name());
                assertEquals("budget", refused.getField());
                assertEquals(755, refused.getRetryAfterSeconds(), "up to the next full hour, never before it");
            }
            assertEquals(BUDGETS.get(kind), readCounts.reads(SALE, kind.name(), HOUR));
            open(PHOTO, word(kind), new ListingViewer("01LEADER", Set.of("ROLE_SALE_LEADER"))).close();

            time = HOUR.plusSeconds(3_600);
            open(PHOTO, word(kind), SALE_VIEWER).close();
            assertEquals(1, readCounts.reads(SALE, kind.name(), time));
        }
    }

    @Test
    void open_firstRefusalOfTheHour_oneWarnLine() {
        useUpEveryBudget();

        for (int refusal = 0; refusal < 3; refusal++) {
            assertThrows(PhotoRateLimitedException.class, () -> service.open(LISTING, PHOTO, "preview", SALE_VIEWER));
        }

        assertEquals(1, log.list.size(), log.list.toString());
        ILoggingEvent line = log.list.getFirst();
        assertEquals(Level.WARN, line.getLevel());
        assertTrue(line.getFormattedMessage().contains(SALE) && line.getFormattedMessage().contains("PREVIEW"),
                line.getFormattedMessage());

        assertThrows(PhotoRateLimitedException.class, () -> service.open(LISTING, PHOTO, "full", SALE_VIEWER));
        assertEquals(2, log.list.size(), "each image has a budget of its own");
    }

    /** Spec 5.5: the staff read tells the health of the intake about a store that does not answer. */
    @Test
    void open_storeDown_slotFreedProbeAsked() {
        store.openDown(true);

        for (int failure = 0; failure < 7; failure++) {
            assertThrows(PhotoStoreUnavailableException.class, () -> service.open(LISTING, PHOTO, "full", SALE_VIEWER));
        }

        assertEquals(7, intake.health.row().failureSeq());
        intake.calls.clear();
        intake.probes.poll(NOW);
        assertEquals(List.of("store.probe QUARANTINE", "store.probe MEDIA"), intake.probedAndClear());
        store.openDown(false);
        open(PHOTO, "full", SALE_VIEWER).close();
    }

    /** Spec 5.5: a lost object is a defect to look at, not a store that is down. */
    @Test
    void open_objectMissing_notAvailableErrorLineSlotFreed() {
        ListingPhoto lost = received(8, CREATED);
        photos.put(lost, member(lost));
        photos.finishReady(lost.id(), CREATED.plusSeconds(180), copies());

        for (int read = 0; read < 7; read++) {
            refused(Reason.MEDIA_NOT_AVAILABLE, () -> service.open(LISTING, lost.id(), "full", SALE_VIEWER));
        }

        assertEquals(7, log.list.size());
        for (ILoggingEvent line : log.list) {
            assertEquals(Level.ERROR, line.getLevel());
            assertTrue(line.getFormattedMessage().contains(lost.id()), line.getFormattedMessage());
            assertFalse(line.getFormattedMessage().contains(lost.id() + "/"), "no key: " + line.getFormattedMessage());
        }
        assertEquals(0, intake.health.row().failureSeq());
    }

    @Test
    void open_closed_streamClosedSlotFreedOnce() {
        PhotoReadView first = open(PHOTO, "full", SALE_VIEWER);
        for (int number = 1; number < 6; number++) {
            open(PHOTO, "full", SALE_VIEWER);
        }
        assertThrows(PhotoRateLimitedException.class, () -> service.open(LISTING, PHOTO, "full", SALE_VIEWER));

        first.close();
        first.close();

        assertEquals(1, store.streamsClosed());
        open(PHOTO, "full", SALE_VIEWER);
        assertThrows(PhotoRateLimitedException.class, () -> service.open(LISTING, PHOTO, "full", SALE_VIEWER));
    }

    /** ADR-011 decision 2: the stream ends at once; its place stays taken until the thread that writes it is back. */
    @Test
    void open_aborted_streamAbortedOnceSlotKeptUntilClosed() {
        PhotoReadView first = open(PHOTO, "full", SALE_VIEWER);
        for (int number = 1; number < 6; number++) {
            open(PHOTO, "full", SALE_VIEWER);
        }

        first.abort();
        first.abort();

        assertEquals(1, store.streamsAborted());
        assertThrows(PhotoRateLimitedException.class, () -> service.open(LISTING, PHOTO, "full", SALE_VIEWER));
        first.close();
        first.abort();
        assertEquals(1, store.streamsAborted(), "a read that is over has nothing to abort");
        open(PHOTO, "full", SALE_VIEWER);
    }

    /** Spec 5.6: the photo, then the budget, each in a short transaction of its own; none while the store is asked. */
    @Test
    void open_storeRead_noTransactionOpen() {
        open(PHOTO, "preview", SALE_VIEWER).close();

        assertEquals(List.of(PhotoObjectKeys.variant(PHOTO, 2, VariantKind.PREVIEW)), store.opens());
        assertEquals(List.of("readCounts.count PREVIEW 1200" + InMemoryMediaStore.IN_TRANSACTION), readCounts.calls());
        assertEquals(2, transactions.begun);
    }

    @Test
    void open_deadlines_fullFiveMinutesOthersOne() {
        Map<VariantKind, Duration> whole = Map.of(VariantKind.FULL, Duration.ofMinutes(5), VariantKind.PREVIEW,
                Duration.ofMinutes(1), VariantKind.THUMBNAIL, Duration.ofMinutes(1));
        for (VariantKind kind : VariantKind.values()) {
            try (PhotoReadView image = open(PHOTO, word(kind), SALE_VIEWER)) {
                assertEquals(NOW.plus(whole.get(kind)), image.deadline(), kind.name());
                assertEquals(Duration.ofSeconds(30), image.noProgressLimit());
                assertFalse(image.toString().contains("/"), "no key in a printed form");
            }
        }
    }

    /** brokerage-agreement E05-S12 spec S12-D10: the read asks E05 at the time its clock shows. */
    @Test
    void rightsPort_oneRequest_oneInstant() {
        OneInstant.assertGiven("open", rights, NOW, () -> open(PHOTO, "full", SALE_VIEWER).close());
    }

    @Test
    void requireServing_switchOff_disabled() {
        refused(Reason.MEDIA_SERVING_DISABLED, () -> serviceWith(settings(true, false)).requireServing());

        assertDoesNotThrow(service::requireServing);
    }

    private ListingPhotoReadService serviceWith(ListingPhotoSettings settings) {
        return new ListingPhotoReadService(listings, photos, rights, readCounts, slots, store, settings, intake.probes,
                new TransactionTemplate(transactions), () -> time);
    }

    /** The image, which must open. */
    private PhotoReadView open(String photoId, String variant, ListingViewer viewer) {
        PhotoReadView image = service.open(LISTING, photoId, variant, viewer);
        assertNotNull(image, "no image was opened");
        return image;
    }

    private ListingPhoto stored(ListingPhoto photo) {
        photos.put(photo, member(photo));
        return photo;
    }

    /** The received photo in its revision, processed by its second attempt, with three copies in the store. */
    private ListingPhoto ready(ListingPhoto received) {
        stored(received);
        finish(received);
        return received;
    }

    private void finish(ListingPhoto received) {
        photos.finishReady(received.id(), CREATED.plusSeconds(180), copies());
        for (VariantKind kind : VariantKind.values()) {
            store.stored(PhotoObjectKeys.variant(received.id(), 2, kind), bytesOf(received.id(), kind));
        }
    }

    private static List<ListingPhotoVariant> copies() {
        return Arrays.stream(VariantKind.values()).map(kind -> new ListingPhotoVariant(kind, 2, "b".repeat(64), 1L, 400,
                300, "test-12", CREATED.plusSeconds(180))).toList();
    }

    private static byte[] bytesOf(String photoId, VariantKind kind) {
        return (kind + " of " + photoId).getBytes(StandardCharsets.UTF_8);
    }

    private static String word(VariantKind kind) {
        return kind.name().toLowerCase(Locale.ROOT);
    }

    private void useUpEveryBudget() {
        BUDGETS.forEach((kind, limit) -> readCounts.put(SALE, kind.name(), HOUR, limit));
    }

    private static void notFound(Executable read) {
        assertThrows(ListingNotFoundException.class, read);
    }

    private static void refused(Reason reason, Executable read) {
        assertEquals(reason, assertThrows(ListingPhotoRefusedException.class, read).reason());
    }
}
