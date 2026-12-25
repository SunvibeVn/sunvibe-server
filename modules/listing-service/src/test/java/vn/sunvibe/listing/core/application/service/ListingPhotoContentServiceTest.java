package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import vn.sunvibe.listing.core.application.command.PhotoBodyInput;
import vn.sunvibe.listing.core.application.command.PhotoArrangeCommand;
import vn.sunvibe.listing.core.application.command.PhotoContentCommand;
import vn.sunvibe.listing.core.application.command.PhotoCreateCommand;
import vn.sunvibe.listing.core.application.command.PhotoRemoveCommand;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException;
import vn.sunvibe.listing.core.application.exception.PhotoContentTooLargeException;
import vn.sunvibe.listing.core.application.exception.PhotoRequestMalformedException;
import vn.sunvibe.listing.core.application.exception.PhotoServerBusyException;
import vn.sunvibe.listing.core.application.query.PhotoContentResult;
import vn.sunvibe.listing.core.application.query.PhotoCreateResult;
import vn.sunvibe.listing.core.application.shared.ListingPhotoDuplicates;
import vn.sunvibe.listing.core.application.shared.PhotoBodySlots;
import vn.sunvibe.listing.core.application.shared.PhotoContentHeaders.ContentHeaders;
import vn.sunvibe.listing.core.application.shared.PhotoIntakeGate;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoCommandUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoJobRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryPhotoIntakeHealthRepository;
import vn.sunvibe.listing.core.testsupport.NoLockWaits;
import vn.sunvibe.listing.core.testsupport.ProbedIntake;
import vn.sunvibe.listing.core.testsupport.RecordingListingPhotoStorePort;
import vn.sunvibe.listing.core.testsupport.RecordingPhotoBodySpoolPort;
import vn.sunvibe.listing.core.testsupport.RecordingPhotographerDirectoryPort;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;
import vn.sunvibe.shared.transaction.ChangeInProgressException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.LISTING;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.OTHER_SALE;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.SALE;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.SALE_VIEWER;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.answer;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.listing;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.member;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.photoId;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.review;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.settings;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.standing;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.uploadKey;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.draft;

/**
 * The content upload of a photo end to end over the real command service (listing-publish US-3 AC-2; E06-S11 spec 4.3
 * rows 2 to 22, 5.6), with fakes: the order of its checks, and what every way out leaves behind. One slot serves the
 * instance, so a slot a path forgot to give back fails its test.
 */
class ListingPhotoContentServiceTest {

    private static final byte[] BYTES = "the bytes of one photo".getBytes(StandardCharsets.UTF_8);
    private static final String OCTET_STREAM = "application/octet-stream";
    private static final PhotoContentCommand CONTENT = new PhotoContentCommand(LISTING, photoId(1));
    private static final long TWENTY_MIB = 20L * 1024 * 1024;

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
    private final List<String> order = new ArrayList<>();
    private final VanishingListings listings = new VanishingListings();
    private final InMemoryListingPhotoRepository photos = new InMemoryListingPhotoRepository(order);
    private final StubAdvertisingRightPort rights = new StubAdvertisingRightPort();
    private final RecordingPhotoBodySpoolPort spool = new RecordingPhotoBodySpoolPort(order);
    private final StoreThenEvent store = new StoreThenEvent(order);
    private final PhotoBodySlots slots = new PhotoBodySlots(settings(true));
    private final AtomicInteger nextId = new AtomicInteger();
    /** The probes' clients, repositories and transactions are none of the fields above. */
    private final ProbedIntake probed = new ProbedIntake(true);
    private final UnclearCommands commands = new UnclearCommands(realCommands());
    private final ListingPhotoContentService service = serviceWith(true);

    @BeforeEach
    void draftOfTheSaleWithOneAwaitingPhoto() {
        listings.put(listing(LISTING, ListingState.UNPUBLISHED, draft(1)));
        rights.standing(standing(false, SALE));
        rights.answer(answer());
        rights.review(review(true, true));
        ListingPhoto photo = photoOf(BYTES);
        photos.put(photo, member(photo));
    }

    @AfterEach
    void everyWayOut_slotFreeSpoolEmpty() {
        assertTrue(slots.tryAcquire(), "the instance's slot was not given back");
        slots.release();
        assertEquals(0, spool.open(), "a spooled body was not closed");
        assertEquals(0, spool.openStreams(), "a stream of a spooled body was not closed");
    }

    @Test
    void upload_headersRefused_beforeAnySlotOrClaim() {
        String digest = digestOf(BYTES);
        long tooLarge = TWENTY_MIB + 1;
        assertTrue(slots.tryAcquire());

        // no slot is free and the photo is unknown: a header is refused before either is seen (rows 2 to 5)
        malformed("Content-Type", true, body("image/jpeg", tooLarge, null));
        malformed("Content-Type", true, body(null, -1, null));
        malformed("Content-Length", false, body(OCTET_STREAM, -1, null));
        assertThrows(PhotoContentTooLargeException.class,
                () -> service.upload(CONTENT, body(OCTET_STREAM, tooLarge, null), SALE_VIEWER));
        assertThrows(PhotoContentTooLargeException.class,
                () -> service.upload(CONTENT, body(OCTET_STREAM, tooLarge, digest), SALE_VIEWER));
        malformed("Content-Digest", false, body(OCTET_STREAM, TWENTY_MIB, null));
        malformed("Content-Digest", false, body(OCTET_STREAM, BYTES.length, "sha-256=:AAAA:"));
        malformed("Content-Digest", false, body(OCTET_STREAM, BYTES.length, "md5=:AAAA:"));

        slots.release();
        assertEquals(List.of(), order);
        assertEquals(List.of(), listings.calls());
    }

    @Test
    void upload_disabled_409BeforeSlot() {
        assertTrue(slots.tryAcquire());

        refused(ListingPhotoRefusedException.Reason.MEDIA_UPLOAD_DISABLED,
                () -> serviceWith(false).upload(CONTENT, valid(), SALE_VIEWER));
        // a refused header still answers first (row 2 before row 6)
        assertThrows(PhotoRequestMalformedException.class, () -> serviceWith(false)
                .upload(CONTENT, body("image/jpeg", BYTES.length, digestOf(BYTES)), SALE_VIEWER));

        slots.release();
        assertEquals(List.of(), order);
    }

    @Test
    void upload_noInstanceSlot_busyRetryAfterTen() {
        assertTrue(slots.tryAcquire());

        // before the claim: an unknown photo answers busy just the same (row 7 before row 8)
        for (PhotoContentCommand command : List.of(CONTENT, new PhotoContentCommand(LISTING, photoId(9)))) {
            assertThrows(PhotoServerBusyException.class, () -> service.upload(command, valid(), SALE_VIEWER));
        }

        slots.release();
        assertEquals(10, PhotoServerBusyException.RETRY_AFTER_SECONDS);
        assertEquals(List.of(), order);
        assertEquals(List.of(), listings.calls());
    }

    @Test
    void upload_claimRefused_slotReleased() {
        assertThrows(ListingNotFoundException.class, () -> service.upload(CONTENT, valid(), OTHER_SALE));
        malformed("Content-Length", false,
                body(OCTET_STREAM, BYTES.length + 1, digestOf(BYTES)));

        assertFalse(order.contains("spool.receive"));
        assertFalse(order.contains("claim"));
        assertFalse(order.contains("release"));
    }

    @Test
    void upload_shortBodyOrDigestMismatch_claimReleasedNoObject() {
        malformed("body", false, new PhotoBodyInput(new ByteArrayInputStream(BYTES, 0, BYTES.length - 1), OCTET_STREAM,
                BYTES.length, digestOf(BYTES)));
        assertAwaitingUnclaimed();

        byte[] other = BYTES.clone();
        other[0]++;
        malformed("Content-Digest", false, new PhotoBodyInput(new ByteArrayInputStream(other), OCTET_STREAM,
                BYTES.length, digestOf(BYTES)));
        assertAwaitingUnclaimed();
        assertFalse(order.contains("store.put"));
    }

    @Test
    void upload_storeDown_unavailableClaimReleased() {
        store.putDown();

        assertThrows(PhotoStoreUnavailableException.class, () -> service.upload(CONTENT, valid(), SALE_VIEWER));

        assertAwaitingUnclaimed();
        assertFalse(order.contains("markReceived"));
    }

    @Test
    void upload_commitRefused_objectDeletedClaimReleased() {
        List<Runnable> between = List.of(
                () -> rights.review(review(false, false)),
                () -> rights.standing(standing(false, OTHER_SALE.userId())),
                () -> rights.standing(standing(true, SALE)),
                () -> photos.markRemoved(LISTING, 1, photoId(1), SALE, now, null));

        for (Runnable event : between) {
            order.clear();
            rights.review(review(true, true));
            rights.standing(standing(false, SALE));
            store.thenRun(event);

            assertThrows(RuntimeException.class, () -> service.upload(CONTENT, valid(), SALE_VIEWER));

            assertEquals(1, order.stream().filter(call -> call.startsWith("store.delete " + photoId(1) + "/")).count());
            assertAwaitingUnclaimed();
        }
    }

    @Test
    void upload_claimReplacedMeanwhile_objectDeletedOtherClaimKept() {
        store.thenRun(() -> {
            String mine = photos.stored(photoId(1)).orElseThrow().claimTokenOrNull();
            photos.release(photoId(1), mine);
            photos.claim(photoId(1), "TOKEN-2", now, now.plusSeconds(900));
        });

        refused(ListingPhotoRefusedException.Reason.MEDIA_UPLOAD_IN_PROGRESS,
                () -> service.upload(CONTENT, valid(), SALE_VIEWER));

        assertEquals(Map.of(), store.objects());
        assertEquals("TOKEN-2", photos.stored(photoId(1)).orElseThrow().claimTokenOrNull());
    }

    @Test
    void upload_deleteFails_refusalStandsClaimReleased() {
        store.thenRun(() -> rights.review(review(false, false)));
        store.deleteDown();

        refused(ListingPhotoRefusedException.Reason.PHOTO_PERMISSION_OFF,
                () -> service.upload(CONTENT, valid(), SALE_VIEWER));

        assertNull(photos.stored(photoId(1)).orElseThrow().claimTokenOrNull());
    }

    @Test
    void upload_existsDefect_claimReleasedNotDeleted() {
        store.everyKeyExists();

        assertThrows(IllegalStateException.class, () -> service.upload(CONTENT, valid(), SALE_VIEWER));

        assertNull(photos.stored(photoId(1)).orElseThrow().claimTokenOrNull());
        assertTrue(order.stream().noneMatch(call -> call.startsWith("store.delete")), order.toString());
    }

    /** SV-387: the store may have kept the bytes although its answer was lost. */
    @Test
    void upload_storeUnavailableOnPut_releasedAndAttemptObjectDeleted() {
        List<String> tokens = new ArrayList<>();
        PhotoStoreUnavailableException lost = new PhotoStoreUnavailableException(null);
        store.thenRun(() -> {
            tokens.add(photos.stored(photoId(1)).orElseThrow().claimTokenOrNull());
            throw lost;
        });

        assertSame(lost, assertThrows(PhotoStoreUnavailableException.class,
                () -> service.upload(CONTENT, valid(), SALE_VIEWER)));

        assertEquals(List.of("store.delete " + photoId(1) + "/" + tokens.getFirst()), deletes());
        assertAwaitingUnclaimed();
        assertFalse(order.contains("markReceived"));
    }

    /** SV-387: the database committed and only its answer was lost, so the photo keeps its source. */
    @Test
    void upload_commitUnclearButReceived_objectKept() {
        commands.commitUnclear(true);

        assertCommitFailureReaches(() -> service.upload(CONTENT, valid(), SALE_VIEWER));

        ListingPhoto photo = photos.stored(photoId(1)).orElseThrow();
        assertEquals(PhotoStatus.RECEIVED, photo.status());
        assertEquals(List.of(photo.quarantineKeyOrNull()), List.copyOf(store.objects().keySet()));
        assertEquals(List.of(), deletes());
        assertEquals(1, photos.writtenHistory().size());
    }

    @Test
    void upload_commitUnclearNotReceived_objectDeletedReleased() {
        commands.commitUnclear(false);

        assertCommitFailureReaches(() -> service.upload(CONTENT, valid(), SALE_VIEWER));

        assertEquals(1, deletes().size());
        assertAwaitingUnclaimed();
    }

    @Test
    void upload_commitUnclearListingGone_objectDeleted() {
        commands.commitUnclear(false);
        store.thenRun(() -> listings.gone = true);

        assertCommitFailureReaches(() -> service.upload(CONTENT, valid(), SALE_VIEWER));

        assertEquals(1, deletes().size());
        assertEquals(Map.of(), store.objects());
    }

    /** Nobody knows what the row holds, so nothing is deleted; the sweep decides (E06-S12 spec 5.8). */
    @Test
    void upload_settleFails_objectKept() {
        commands.commitUnclear(true);
        commands.settleDown = true;

        assertCommitFailureReaches(() -> service.upload(CONTENT, valid(), SALE_VIEWER));

        assertEquals(List.of(photos.stored(photoId(1)).orElseThrow().quarantineKeyOrNull()),
                List.copyOf(store.objects().keySet()));
        assertEquals(List.of(), deletes());
    }

    /** SV-472: another change still holds the listing. The object stays, and the request may be sent again at once. */
    @Test
    void upload_settleHeldUp_objectKept_claimGivenBack() {
        commands.commitUnclear(false);
        commands.settleHeldUp = true;

        assertCommitFailureReaches(() -> service.upload(CONTENT, valid(), SALE_VIEWER));

        assertEquals(1, store.objects().size());
        assertEquals(List.of(), deletes());
        commands.unclear = false;
        assertDoesNotThrow(() -> service.upload(CONTENT, valid(), SALE_VIEWER));
    }

    /** The same when the receipt was stored and only its answer was lost: the photo keeps its source. */
    @Test
    void upload_receiptStoredAndSettleHeldUp_photoStaysReceivedWithItsObject() {
        commands.commitUnclear(true);
        commands.settleHeldUp = true;

        assertCommitFailureReaches(() -> service.upload(CONTENT, valid(), SALE_VIEWER));

        ListingPhoto photo = photos.stored(photoId(1)).orElseThrow();
        assertEquals(PhotoStatus.RECEIVED, photo.status());
        assertEquals(List.of(photo.quarantineKeyOrNull()), List.copyOf(store.objects().keySet()));
        assertEquals(List.of(), deletes());
    }

    @Test
    void upload_eachFailure_firstFailureReachesTheCaller() {
        PhotoStoreUnavailableException lost = new PhotoStoreUnavailableException(null);
        Executable lostPut = () -> {
            store.thenRun(() -> {
                throw lost;
            });
            service.upload(CONTENT, valid(), SALE_VIEWER);
        };

        commands.releaseDown = true;
        assertSame(lost, assertThrows(RuntimeException.class, lostPut));
        commands.releaseDown = false;

        store.deleteDown();
        assertSame(lost, assertThrows(RuntimeException.class, lostPut));
        commands.commitUnclear(false);
        assertCommitFailureReaches(() -> service.upload(CONTENT, valid(), SALE_VIEWER));

        // the last one: its claim stays, so the photo takes no other upload here
        commands.settleDown = true;
        assertCommitFailureReaches(() -> service.upload(CONTENT, valid(), SALE_VIEWER));
    }

    @Test
    void upload_valid_received202OneRow() {
        PhotoContentResult result = service.upload(CONTENT, valid(), SALE_VIEWER);

        ListingPhoto photo = photos.stored(photoId(1)).orElseThrow();
        assertEquals(PhotoStatus.RECEIVED, photo.status());
        assertEquals(PhotoStatus.RECEIVED, result.photo().status());
        assertEquals(photoId(1), result.photo().photoId());
        assertFalse(photo.receivedAtOrNull().isBefore(now));
        assertEquals(photo.receivedAtOrNull().truncatedTo(ChronoUnit.MICROS), photo.receivedAtOrNull());
        assertEquals(List.of(photo.quarantineKeyOrNull()), List.copyOf(store.objects().keySet()));
        assertArrayEquals(BYTES, store.objects().get(photo.quarantineKeyOrNull()));
        assertEquals(List.of(ListingHistoryAction.PHOTO_ADDED),
                photos.writtenHistory().stream().map(ListingHistoryEntry::action).toList());
        // the body has ten minutes from its claim, and its file is gone before the commit
        Instant deadline = spool.deadlines().getFirst();
        assertFalse(deadline.isBefore(now.plus(Duration.ofMinutes(10))));
        assertTrue(deadline.isBefore(now.plus(Duration.ofMinutes(11))));
        assertEquals(List.of("claim", "spool.receive", "store.put", "spool.close", "markReceived"), order.stream()
                .filter(call -> call.startsWith("spool") || call.startsWith("store") || call.equals("claim")
                        || call.equals("markReceived") || call.equals("release")).toList());
    }

    /** {@link #everyWayOut_slotFreeSpoolEmpty} checks the slot and the spool after each of these in one instance. */
    @Test
    void upload_everyExit_slotReleasedSpoolDeleted() {
        store.thenRun(() -> rights.review(review(false, false)));
        assertThrows(ListingPhotoRefusedException.class, () -> service.upload(CONTENT, valid(), SALE_VIEWER));
        everyWayOut_slotFreeSpoolEmpty();
        rights.review(review(true, true));
        malformed("body", false, new PhotoBodyInput(InputStream.nullInputStream(), OCTET_STREAM, BYTES.length,
                digestOf(BYTES)));
        everyWayOut_slotFreeSpoolEmpty();

        // the photo is still waiting, so the same upload may be sent again
        assertEquals(PhotoStatus.RECEIVED, service.upload(CONTENT, valid(), SALE_VIEWER).photo().status());
        everyWayOut_slotFreeSpoolEmpty();
        refused(ListingPhotoRefusedException.Reason.MEDIA_CONTENT_ALREADY_RECEIVED,
                () -> service.upload(CONTENT, valid(), SALE_VIEWER));
        assertEquals(1, photos.writtenHistory().size());
    }

    /** E06-S13 spec 5.5: the next run or sweep asks the store; the upload's answer is the one it always gave. */
    @Test
    void upload_storeDown_probeAskedAnswerStays503() {
        store.putDown();

        assertThrows(PhotoStoreUnavailableException.class, () -> service.upload(CONTENT, valid(), SALE_VIEWER));

        Instant failedAt = probed.health.row().lastFailureAtOrNull();
        assertEquals(1, probed.health.row().failureSeq());
        assertFalse(failedAt.isBefore(now));
        assertEquals(failedAt.truncatedTo(ChronoUnit.MICROS), failedAt);
        assertEquals(List.of(), probed.probedAndClear(), "the upload does not wait for the probe");
        probed.probes.poll(failedAt);
        assertEquals(List.of("store.probe QUARANTINE", "store.probe MEDIA"), probed.probedAndClear());

        probed.health.onCall = call -> {
            throw new IllegalStateException("the row is away");
        };
        assertThrows(PhotoStoreUnavailableException.class, () -> service.upload(CONTENT, valid(), SALE_VIEWER));
        assertAwaitingUnclaimed();
    }

    /** What a caller did, or what became of the photo meanwhile, says nothing about the store. */
    @Test
    void upload_clientGone_asksNothing() {
        InputStream gone = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("the client went away");
            }
        };
        assertThrows(RuntimeException.class, () -> service.upload(CONTENT,
                new PhotoBodyInput(gone, OCTET_STREAM, BYTES.length, digestOf(BYTES)), SALE_VIEWER));
        malformed("body", false, new PhotoBodyInput(new ByteArrayInputStream(BYTES, 0, BYTES.length - 1), OCTET_STREAM,
                BYTES.length, digestOf(BYTES)));
        assertThrows(ListingNotFoundException.class, () -> service.upload(CONTENT, valid(), OTHER_SALE));
        store.thenRun(() -> rights.review(review(false, false)));
        assertThrows(ListingPhotoRefusedException.class, () -> service.upload(CONTENT, valid(), SALE_VIEWER));

        assertEquals(0, probed.health.row().failureSeq());
        probed.probes.poll(now.plusSeconds(3600));
        assertEquals(List.of(), probed.probedAndClear());
    }

    private ListingPhotoContentService serviceWith(boolean uploadEnabled) {
        return new ListingPhotoContentService(commands, slots, spool, store, settings(uploadEnabled), probed.probes);
    }

    private ListingPhotoCommandService realCommands() {
        return new ListingPhotoCommandService(listings, photos, new InMemoryListingPhotoJobRepository(),
                new ListingPhotoDuplicates(photos, sha256 -> false, new StubUnitInventoryPort()), rights,
                new RecordingPhotographerDirectoryPort(), ids -> Map.of(), () -> "01ID" + nextId.incrementAndGet(),
                settings(true), new PhotoIntakeGate(new InMemoryPhotoIntakeHealthRepository()),
                NoLockWaits.transaction(), new NoLockWaits());
    }

    /** The keys the upload asked the store to delete, each as the call it was. */
    private List<String> deletes() {
        return order.stream().filter(call -> call.startsWith("store.delete")).toList();
    }

    private void assertCommitFailureReaches(Executable upload) {
        assertSame(commands.commitFailure, assertThrows(RuntimeException.class, upload));
    }

    private ListingPhoto photoOf(byte[] bytes) {
        return ListingPhoto.create(photoId(1), LISTING, SALE, uploadKey(1), SALE,
                FreshnessPolicy.today(now).minusDays(5), SpaceLabel.BEDROOM, null, true, true, true, bytes.length,
                HexFormat.of().formatHex(sha256(bytes)), now);
    }

    private void malformed(String field, boolean unsupportedMediaType, PhotoBodyInput body) {
        PhotoRequestMalformedException malformed = assertThrows(PhotoRequestMalformedException.class,
                () -> service.upload(CONTENT, body, SALE_VIEWER));
        assertEquals(field, malformed.getField());
        assertEquals(unsupportedMediaType, malformed.isUnsupportedMediaType());
    }

    private void assertAwaitingUnclaimed() {
        ListingPhoto photo = photos.stored(photoId(1)).orElseThrow();
        assertEquals(PhotoStatus.AWAITING_CONTENT, photo.status());
        assertNull(photo.claimTokenOrNull());
        assertEquals(Map.of(), store.objects());
        assertEquals(List.of(), photos.writtenHistory());
        assertTrue(order.contains("release"));
    }

    private static PhotoBodyInput valid() {
        return body(OCTET_STREAM, BYTES.length, digestOf(BYTES));
    }

    private static PhotoBodyInput body(String contentType, long length, String digest) {
        return new PhotoBodyInput(new ByteArrayInputStream(BYTES), contentType, length, digest);
    }

    private static String digestOf(byte[] bytes) {
        return "sha-256=:" + Base64.getEncoder().encodeToString(sha256(bytes)) + ":";
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void refused(ListingPhotoRefusedException.Reason reason, Executable upload) {
        assertEquals(reason, assertThrows(ListingPhotoRefusedException.class, upload).reason());
    }

    /** Listings whose rows can be gone when a command locks them. */
    private static final class VanishingListings extends InMemoryListingRepository {

        private boolean gone;

        @Override
        protected Optional<Long> lockedVersion(String listingId) {
            return gone ? Optional.empty() : super.lockedVersion(listingId);
        }
    }

    /**
     * The real commands, whose commit can go through or not and then fail as a lost connection does, and whose release
     * and settle can fail. A release fails after its work, so the photo is free for the next upload of the test; a settle
     * that fails did nothing.
     */
    private static final class UnclearCommands implements ListingPhotoCommandUseCase {

        private final ListingPhotoCommandUseCase real;
        private final RuntimeException commitFailure = new IllegalStateException("the commit did not answer");
        private boolean unclear;
        private boolean commits;
        private boolean releaseDown;
        private boolean settleDown;
        private boolean settleHeldUp;

        private UnclearCommands(ListingPhotoCommandUseCase real) {
            this.real = real;
        }

        private void commitUnclear(boolean goesThrough) {
            unclear = true;
            commits = goesThrough;
        }

        @Override
        public PhotoCreateResult create(PhotoCreateCommand command, ListingViewer viewer) {
            return real.create(command, viewer);
        }

        @Override
        public void remove(PhotoRemoveCommand command, ListingViewer viewer) {
            real.remove(command, viewer);
        }

        @Override
        public void arrange(PhotoArrangeCommand command, ListingViewer viewer) {
            real.arrange(command, viewer);
        }

        @Override
        public ContentClaim claimContent(PhotoContentCommand command, ContentHeaders declared, ListingViewer viewer) {
            return real.claimContent(command, declared, viewer);
        }

        @Override
        public PhotoContentResult commitContent(PhotoContentCommand command, String token, String quarantineKey,
                                                Instant receivedAt, ListingViewer viewer) {
            if (!unclear) {
                return real.commitContent(command, token, quarantineKey, receivedAt, viewer);
            }
            if (commits) {
                real.commitContent(command, token, quarantineKey, receivedAt, viewer);
            }
            throw commitFailure;
        }

        @Override
        public void releaseContentClaim(String photoId, String token) {
            real.releaseContentClaim(photoId, token);
            if (releaseDown) {
                throw new IllegalStateException("the release did not answer");
            }
        }

        @Override
        public boolean settleContentClaim(String listingId, String photoId, String token, String quarantineKey) {
            if (settleDown) {
                throw new IllegalStateException("the settle did not answer");
            }
            if (settleHeldUp) {
                throw new ChangeInProgressException(new IllegalStateException("held"));
            }
            return real.settleContentClaim(listingId, photoId, token, quarantineKey);
        }
    }

    /** A store after whose next successful put something happens, before the upload commits. */
    private static final class StoreThenEvent extends RecordingListingPhotoStorePort {

        private Runnable event = () -> { };

        private StoreThenEvent(List<String> calls) {
            super(calls);
        }

        private void thenRun(Runnable next) {
            event = next;
        }

        @Override
        public String put(String photoId, String claimToken, InputStream content, long length) {
            String key = super.put(photoId, claimToken, content, length);
            Runnable next = event;
            event = () -> { };
            next.run();
            return key;
        }
    }
}
