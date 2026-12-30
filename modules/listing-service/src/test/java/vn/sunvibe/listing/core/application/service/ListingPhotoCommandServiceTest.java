package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import vn.sunvibe.listing.core.application.command.PhotoArrangeCommand;
import vn.sunvibe.listing.core.application.command.PhotoContentCommand;
import vn.sunvibe.listing.core.application.command.PhotoCreateCommand;
import vn.sunvibe.listing.core.application.command.PhotoRemoveCommand;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException;
import vn.sunvibe.listing.core.application.exception.ListingRefusedException;
import vn.sunvibe.listing.core.application.exception.PhotoRateLimitedException;
import vn.sunvibe.listing.core.application.exception.PhotoRequestMalformedException;
import vn.sunvibe.listing.core.application.query.ListingPhotoView;
import vn.sunvibe.listing.core.application.query.PhotoContentResult;
import vn.sunvibe.listing.core.application.query.PhotoCreateResult;
import vn.sunvibe.listing.core.application.shared.ListingPhotoDuplicates;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings;
import vn.sunvibe.listing.core.application.shared.PhotoContentHeaders.ContentHeaders;
import vn.sunvibe.listing.core.application.shared.PhotoIntakeGate;
import vn.sunvibe.listing.core.application.shared.external.account.StaffDirectoryPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingAnswerFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitPlacementFacts;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoCommandUseCase.ContentClaim;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.exception.ListingChangedException;
import vn.sunvibe.listing.core.domain.exception.PhotoDetailsException;
import vn.sunvibe.listing.core.domain.exception.PhotoUploadKeyTakenException;
import vn.sunvibe.listing.core.domain.exception.RevisionStateException;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RevisionRule;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.photo.DraftPhotos;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.PhotoArrangement;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRule;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.model.photo.PhotoViolation;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoJobRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryPhotoIntakeHealthRepository;
import vn.sunvibe.listing.core.testsupport.NoLockWaits;
import vn.sunvibe.listing.core.testsupport.OneInstant;
import vn.sunvibe.listing.core.testsupport.RecordingPhotographerDirectoryPort;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.CAPTURED_ON;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.LISTING;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.OTHER_LISTING;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.OTHER_SALE;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.SALE;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.SALE_VIEWER;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.SHA256;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.SIZE;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.UNIT;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.answer;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.awaiting;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.claimed;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.finished;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.listing;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.member;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.photo;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.photoId;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.received;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.receivedElsewhere;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.removedMember;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.review;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.settings;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.standing;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.uploadKey;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.completeDraft;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.draft;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.pending;

/**
 * The photo commands (listing-publish US-3 AC-1, AC-2, AC-4, BR-5; E06-S11 spec 4.2 to 4.4, 5.5), with fakes, in the
 * order of checks of the spec's tables. The clock is the real one, so stored times are set around it.
 */
class ListingPhotoCommandServiceTest {

    private static final String PHOTOGRAPHER = "01PHOTOGRAPHER";
    private static final String TOKEN = "TOKEN-1";
    private static final String OBJECT = "OBJECT-1";
    private static final String MALFORMED = "not-an-id";
    private static final String CAPTION = "Phòng ngủ có cửa sổ lớn";
    private static final ContentHeaders DECLARED = new ContentHeaders(SIZE, SHA256);
    private static final PhotoContentCommand CONTENT = new PhotoContentCommand(LISTING, photoId(1));
    /** A receipt two days after the fixtures' capture date, whatever today is: the date of a photo is checked again. */
    private static final Instant ARRIVED = CAPTURED_ON.plusDays(2).atStartOfDay().toInstant(ZoneOffset.UTC);

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
    private final LocalDate today = FreshnessPolicy.today(now);
    /** The calls of the photo fake and the locks of the others, in one order. */
    private final List<String> order = new ArrayList<>();
    private final ContendedListings listings = new ContendedListings();
    private final InMemoryListingPhotoRepository photos = new InMemoryListingPhotoRepository(order);
    private final StubAdvertisingRightPort rights = new OrderedRights();
    private final RecordingPhotographerDirectoryPort photographers = new RecordingPhotographerDirectoryPort()
            .with(SALE, "Sale Một").with(PHOTOGRAPHER, "Người Chụp");
    private final StaffDirectoryPort staff = ids -> {
        Map<String, String> names = Map.of(SALE, "Sale Một", PHOTOGRAPHER, "Người Chụp");
        return ids.stream().filter(names::containsKey).distinct().collect(Collectors.toMap(id -> id, names::get));
    };
    /** The hashes survey answers yes for. */
    private final Set<String> surveyPhotos = new HashSet<>();
    private final StubUnitInventoryPort units = new StubUnitInventoryPort();
    private final InMemoryListingPhotoJobRepository jobs = new InMemoryListingPhotoJobRepository();
    private final PhotoIntakeGate gate = new PhotoIntakeGate(new InMemoryPhotoIntakeHealthRepository());
    private final AtomicInteger nextId = new AtomicInteger();
    private final ListingPhotoCommandService service = serviceOver(photos, settings(true));

    @BeforeEach
    void draftOfTheSaleWithBothPermissions() {
        listings.put(listing(LISTING, ListingState.UNPUBLISHED, completeDraft(1)));
        rights.standing(standing(false, SALE));
        rights.answer(answer());
        rights.review(review(true, true));
    }

    // the scope behind the row lock: E06-S12 spec 5.5, S12-AC-13

    /** listing BR-16: the lead was given to another Sale while the command waited for the row. */
    @Test
    void eachCommand_assigneeChangedWhileWaiting_notFoundNothingWritten() {
        photosOfEachCommand();
        List<RevisionPhotoEntry> before = photos.entries();
        listings.whileWaiting = () -> rights.standing(standing(false, OTHER_SALE.userId()));

        assertAll(eachCommand().stream().map(command -> () -> {
            rights.standing(standing(false, SALE));
            notFound(command);
        }));
        assertNoWrite(before);
    }

    /** listing-publish US-9 AC-3: the agreement ended while the command waited; its own "not found" still comes first. */
    @Test
    void eachCommand_agreementEndedWhileWaiting_archivedNothingWritten() {
        photosOfEachCommand();
        List<RevisionPhotoEntry> before = photos.entries();
        listings.whileWaiting = () -> rights.standing(standing(true, SALE));

        assertAll(eachCommand().stream().map(command -> () -> {
            rights.standing(standing(false, SALE));
            archived(command);
        }));
        List<Executable> unknown = List.of(
                () -> service.create(new Request().revision(2).build(), SALE_VIEWER),
                () -> service.claimContent(content(9), DECLARED, SALE_VIEWER),
                () -> service.commitContent(content(9), TOKEN, OBJECT, ARRIVED, SALE_VIEWER),
                () -> service.remove(removal(9), SALE_VIEWER),
                () -> service.remove(new PhotoRemoveCommand(LISTING, 2, photoId(3)), SALE_VIEWER));
        assertAll(unknown.stream().map(command -> () -> {
            rights.standing(standing(false, SALE));
            notFound(command);
        }));
        assertNoWrite(before);
    }

    /** A read before the lock would be answered again after it, with the assignee of before (E06-S12 spec 5.5). */
    @Test
    void eachCommand_standing_askedOnceAfterTheRowLock() throws Throwable {
        photosOfEachCommand();
        for (Executable command : eachCommand()) {
            long before = standingsAsked();
            AtomicLong atTheLock = new AtomicLong(-1);
            listings.whileWaiting = () -> atTheLock.set(standingsAsked());

            command.execute();

            assertEquals(before, atTheLock.get(), "asked before the row was held");
            assertEquals(before + 1, standingsAsked());
        }
    }

    /** The listing was deleted while the command waited: who asks still decides what they may read of it. */
    @Test
    void rowGoneAtTheLock_threeCallers_threeAnswers() {
        photosOfEachCommand();
        List<RevisionPhotoEntry> before = photos.entries();
        listings.rowGone = true;

        listings.whileWaiting = () -> rights.standing(standing(false, OTHER_SALE.userId()));
        assertAll(eachCommand().stream().map(command -> () -> {
            rights.standing(standing(false, SALE));
            notFound(command);
        }));
        listings.whileWaiting = () -> rights.standing(standing(true, SALE));
        assertAll(eachCommand().stream().map(command -> () -> {
            rights.standing(standing(false, SALE));
            archived(command);
        }));
        listings.whileWaiting = () -> { };
        rights.standing(standing(false, SALE));
        assertAll(eachCommand().stream()
                .map(command -> () -> assertThrows(ListingChangedException.class, command)));
        assertNoWrite(before);
    }

    // create: spec 4.2 rows 5 to 16

    @Test
    void create_uploadsDisabled_409Disabled() {
        ListingPhotoCommandService off = serviceOver(photos, settings(false));

        for (String listingId : List.of(LISTING, MALFORMED)) {
            refused(ListingPhotoRefusedException.Reason.MEDIA_UPLOAD_DISABLED,
                    () -> off.create(new Request().listing(listingId).build(), SALE_VIEWER));
        }
        assertEquals(List.of(), order);
        assertEquals(List.of(), listings.calls());
        assertEquals(List.of(), rights.calls());
    }

    @Test
    void create_otherSaleUnknownOrNoStanding_notFound() {
        assertAll(
                () -> notFound(() -> service.create(new Request().listing(MALFORMED).build(), SALE_VIEWER)),
                () -> notFound(() -> service.create(new Request().listing(null).build(), SALE_VIEWER)),
                () -> notFound(() -> service.create(new Request().revision(null).build(), SALE_VIEWER)));
        assertEquals(List.of(), listings.calls());
        assertEquals(List.of(), rights.calls());

        notFound(() -> service.create(new Request().build(), OTHER_SALE));
        notFound(() -> service.create(new Request().listing(OTHER_LISTING).build(), SALE_VIEWER));
        notFound(() -> service.create(new Request().revision(2).build(), SALE_VIEWER));
        for (String role : List.of("ROLE_SALES_MANAGER", "ROLE_ADMIN", "ROLE_LISTING_REVIEWER")) {
            notFound(() -> service.create(new Request().build(), new ListingViewer(SALE, Set.of(role))));
        }
        rights.standing(standing(false, null));
        notFound(() -> service.create(new Request().build(), SALE_VIEWER));
        assertNothingSaved(0);
    }

    @Test
    void create_standingGone_notFound() {
        ListingPhotoCommandService noStanding = new ListingPhotoCommandService(listings, photos, jobs,
                duplicatesOver(photos), new StubAdvertisingRightPort(), photographers, staff, this::generateId,
                settings(true), gate,
                NoLockWaits.transaction(), new NoLockWaits());

        notFound(() -> noStanding.create(new Request().build(), SALE_VIEWER));
        assertNothingSaved(0);
    }

    @Test
    void create_archivedStaleOrNotDraft_409InOrder() {
        rights.standing(standing(true, SALE));
        listings.rowGone = true;
        archived(() -> service.create(new Request().build(), SALE_VIEWER));
        listings.rowGone = false;
        archived(() -> service.create(new Request().build(), SALE_VIEWER));
        // row 6 answers before row 7: a revision the archived listing does not have
        notFound(() -> service.create(new Request().revision(2).build(), SALE_VIEWER));

        rights.standing(standing(false, SALE));
        listings.put(listing(OTHER_LISTING, ListingState.ARCHIVED, pending(1)));
        archived(() -> service.create(new Request().listing(OTHER_LISTING).build(), SALE_VIEWER));

        listings.rowGone = true;
        assertThrows(ListingChangedException.class, () -> service.create(new Request().build(), SALE_VIEWER));
        listings.rowGone = false;

        listings.whileWaiting = () -> submitted(listings);
        notDraft(() -> service.create(new Request().build(), SALE_VIEWER));
        assertNothingSaved(0);
        assertFalse(rights.calls().stream().anyMatch(call -> call.startsWith("answerUnderShareLock")));
    }

    @Test
    void create_archivedWhileWaitingForTheRow_archived() {
        listings.whileWaiting = () -> listings.update(listing(LISTING, ListingState.ARCHIVED, draft(1)));

        archived(() -> service.create(new Request().build(), SALE_VIEWER));
        assertNothingSaved(0);
    }

    @Test
    void create_sameBodyLiveMember_replay200() {
        PhotoCreateResult first = service.create(new Request().caption("  " + CAPTION + " ").build(), SALE_VIEWER);
        assertFalse(first.replayed());
        assertEquals(1, photos.stored().size());
        // a replay answers whatever the permission is now: the photo is there already
        rights.review(review(false, false));

        PhotoCreateResult again = service.create(new Request().caption(CAPTION).build(), SALE_VIEWER);

        assertEquals(new PhotoCreateResult(first.photo(), true), again);
        assertEquals(1, photos.stored().size());
        assertEquals(1, photos.entries().size());
    }

    /** E06-S12 spec 3.6: a finished photo is still the one the key recorded; the answer says what became of it. */
    @Test
    void create_replayOfFinishedPhoto_answersItsStatus() {
        // the time to start the upload is long over: only its bytes keep a finished photo in the revision
        Instant created = now.minus(Duration.ofHours(3));
        List<ListingPhoto> each = List.of(stored(finished(1, PhotoStatus.READY, null, created)),
                stored(finished(2, PhotoStatus.REJECTED, PhotoRejectionReason.UNREADABLE, created)),
                stored(finished(3, PhotoStatus.FAILED, null, created)));

        for (ListingPhoto photo : each) {
            PhotoCreateResult again = service.create(sameAs(photo), SALE_VIEWER);

            assertEquals(new PhotoCreateResult(new ListingPhotoView(photo.id(), photo.status(), SpaceLabel.BEDROOM,
                    null, CAPTURED_ON, SALE, "Sale Một", created, null, SIZE, photo.rejectionReasonOrNull(), false,
                    false), true), again);
        }
        assertEquals(3, photos.stored().size());
    }

    @Test
    void create_otherBodyOrDeadMember_keyReused() {
        LocalDate capturedOn = today.minusDays(5);
        service.create(new Request().build(), SALE_VIEWER);
        listings.put(listing(OTHER_LISTING, ListingState.UNPUBLISHED, draft(1)));

        List<Request> others = List.of(new Request().photographer(SALE), new Request().capturedOn(capturedOn.minusDays(1)),
                new Request().label(SpaceLabel.KITCHEN), new Request().caption("Khác"), new Request().size(SIZE + 1),
                new Request().sha256("b".repeat(64)), new Request().listing(OTHER_LISTING));
        for (Request other : others) {
            keyReused(() -> service.create(other.build(), SALE_VIEWER));
        }
        assertEquals(1, photos.stored().size());

        ListingPhoto expired = awaiting(2, now.minus(Duration.ofMinutes(61)));
        photos.put(expired, member(expired));
        keyReused(() -> service.create(sameAs(expired), SALE_VIEWER));
        ListingPhoto removed = received(3, now.minusSeconds(600));
        photos.put(removed, removedMember(removed));
        keyReused(() -> service.create(sameAs(removed), SALE_VIEWER));
        assertEquals(3, photos.stored().size());
    }

    @Test
    void create_sameBodyOnAnotherRevision_keyReused() {
        InMemoryListingRepository twoRevisions = new InMemoryListingRepository();
        twoRevisions.put(listing(LISTING, ListingState.UNPUBLISHED,
                RevisionFixtures.withStatus(1, RevisionStatus.CANCELLED), draft(2)));
        ListingPhotoCommandService second = new ListingPhotoCommandService(twoRevisions, photos, jobs,
                duplicatesOver(photos), rights, photographers, staff, this::generateId, settings(true), gate,
                NoLockWaits.transaction(), new NoLockWaits());
        ListingPhoto earlier = stored(received(2, now.minusSeconds(600)));

        keyReused(() -> second.create(sameAs(earlier, 2), SALE_VIEWER));
        assertEquals(1, photos.stored().size());
    }

    @Test
    void create_anotherUploadersKey_notAReplay() {
        service.create(new Request().build(), SALE_VIEWER);
        rights.standing(standing(false, OTHER_SALE.userId()));

        PhotoCreateResult result = service.create(new Request().build(), OTHER_SALE);

        assertFalse(result.replayed());
        assertEquals(2, photos.stored().size());
    }

    /** E06S11-P16: a create on another listing may commit the key between the read and the insert. */
    @Test
    void create_keyTakenAtInsert_keyTakenNotReplay() {
        List<String> calls = new ArrayList<>();
        InMemoryListingPhotoRepository lateKey = new InMemoryListingPhotoRepository(calls) {
            @Override
            public Optional<ListingPhoto> findByUploadKey(String uploadedBy, String uploadKey) {
                super.findByUploadKey(uploadedBy, uploadKey);
                return Optional.empty();
            }
        };
        ListingPhoto other = awaiting(1, now.minusSeconds(60));
        lateKey.put(other, member(other));
        ListingPhotoCommandService lateService = serviceOver(lateKey, settings(true));

        assertThrows(PhotoUploadKeyTakenException.class,
                () -> lateService.create(new Request().key(other.uploadKey()).build(), SALE_VIEWER));

        assertEquals("insert", calls.getLast());
        assertEquals(1, lateKey.stored().size());
    }

    @Test
    void create_permissionOffOrExteriorOff_409() {
        rights.review(review(false, false));
        refused(ListingPhotoRefusedException.Reason.PHOTO_PERMISSION_OFF,
                () -> service.create(new Request().build(), SALE_VIEWER));
        refused(ListingPhotoRefusedException.Reason.PHOTO_PERMISSION_OFF,
                () -> service.create(new Request().label(SpaceLabel.EXTERIOR).build(), SALE_VIEWER));
        assertNothingSaved(0);

        rights.review(review(true, false));
        refused(ListingPhotoRefusedException.Reason.EXTERIOR_PERMISSION_OFF,
                () -> service.create(new Request().label(SpaceLabel.EXTERIOR).build(), SALE_VIEWER));
        assertNothingSaved(0);
        for (SpaceLabel label : SpaceLabel.values()) {
            if (label != SpaceLabel.EXTERIOR) {
                service.create(new Request().key(uploadKey(100 + label.ordinal())).label(label).build(), SALE_VIEWER);
            }
        }
        assertEquals(SpaceLabel.values().length - 1, photos.stored().size());
    }

    @Test
    void create_noAnswerOfE05_permissionOff() {
        StubAdvertisingRightPort noLock = new StubAdvertisingRightPort();
        noLock.standing(standing(false, SALE));
        noLock.review(review(true, true));
        StubAdvertisingRightPort noReview = new StubAdvertisingRightPort();
        noReview.standing(standing(false, SALE));
        noReview.answer(answer());

        for (StubAdvertisingRightPort silent : List.of(noLock, noReview)) {
            ListingPhotoCommandService unanswered = new ListingPhotoCommandService(listings, photos, jobs,
                    duplicatesOver(photos), silent, photographers, staff, this::generateId, settings(true), gate,
                NoLockWaits.transaction(), new NoLockWaits());
            refused(ListingPhotoRefusedException.Reason.PHOTO_PERMISSION_OFF,
                    () -> unanswered.create(new Request().build(), SALE_VIEWER));
        }
        assertNothingSaved(0);
    }

    @Test
    void create_twentyLive_limitReached() {
        for (int number = 1; number <= 19; number++) {
            ListingPhoto stored = number % 2 == 0 ? received(number, now.minus(Duration.ofHours(2)))
                    : awaiting(number, now.minusSeconds(number));
            photos.put(stored, member(stored));
        }
        service.create(new Request().build(), SALE_VIEWER);

        // checked before the details (row 13 before row 14)
        refused(ListingPhotoRefusedException.Reason.PHOTO_LIMIT_REACHED, () -> service.create(
                new Request().key(uploadKey(901)).capturedOn(today.plusDays(2)).build(), SALE_VIEWER));
        assertEquals(20, photos.stored().size());
    }

    @Test
    void create_expiredOrRemovedPhotos_notCounted() {
        for (int number = 1; number <= 18; number++) {
            ListingPhoto stored = received(number, now.minus(Duration.ofHours(2)));
            photos.put(stored, member(stored));
        }
        ListingPhoto expired = awaiting(19, now.minus(Duration.ofMinutes(61)));
        photos.put(expired, member(expired));
        ListingPhoto removed = received(20, now.minus(Duration.ofHours(2)));
        photos.put(removed, removedMember(removed));

        service.create(new Request().build(), SALE_VIEWER);
        service.create(new Request().key(uploadKey(901)).build(), SALE_VIEWER);

        refused(ListingPhotoRefusedException.Reason.PHOTO_LIMIT_REACHED,
                () -> service.create(new Request().key(uploadKey(902)).build(), SALE_VIEWER));
    }

    @Test
    void create_detailsRefused_entriesInOrder() {
        PhotoDetailsException future = assertThrows(PhotoDetailsException.class, () -> service.create(new Request()
                .capturedOn(today.plusDays(2)).photographer("01NOBODY")
                .caption("Gọi 0905123456 hoặc www.nha-dep.vn").build(), SALE_VIEWER));
        assertEquals(List.of(PhotoViolation.capturedOn(PhotoRule.IN_FUTURE), PhotoViolation.photographer(),
                PhotoViolation.caption(RevisionRule.PHONE_NUMBER), PhotoViolation.caption(RevisionRule.LINK)),
                future.violations());

        PhotoDetailsException early = assertThrows(PhotoDetailsException.class,
                () -> service.create(new Request().capturedOn(today.minusDays(62)).build(), SALE_VIEWER));
        assertEquals(List.of(PhotoViolation.capturedOn(PhotoRule.TOO_EARLY)), early.violations());
        assertEquals(List.of("01NOBODY", PHOTOGRAPHER), photographers.asked());
        assertNothingSaved(0);
    }

    @Test
    void create_sixtyRecordsInHour_rateLimitedRetryAfter() {
        // 60 records on a revision they no longer fill: removed photos count as records all the same
        Instant oldest = now.minus(Duration.ofMinutes(59));
        for (int number = 1; number <= 60; number++) {
            ListingPhoto stored = received(number, number == 1 ? oldest : now.minusSeconds(number));
            photos.put(stored, removedMember(stored));
        }
        ListingPhoto older = received(61, now.minus(Duration.ofMinutes(61)));
        photos.put(older, removedMember(older));

        PhotoRateLimitedException limited = assertThrows(PhotoRateLimitedException.class,
                () -> service.create(new Request().build(), SALE_VIEWER));

        assertEquals("records", limited.getField());
        assertTrue(limited.getRetryAfterSeconds() >= 1 && limited.getRetryAfterSeconds() <= 60,
                () -> "seconds until the oldest leaves the hour: " + limited.getRetryAfterSeconds());
        assertEquals(61, photos.stored().size());
    }

    @Test
    void create_sixtiethRecordInHour_created() {
        for (int number = 1; number <= 59; number++) {
            ListingPhoto stored = received(number, now.minusSeconds(number));
            photos.put(stored, removedMember(stored));
        }

        assertFalse(service.create(new Request().build(), SALE_VIEWER).replayed());
        assertThrows(PhotoRateLimitedException.class,
                () -> service.create(new Request().key(uploadKey(901)).build(), SALE_VIEWER));
    }

    @Test
    void create_valid_awaitingDeadlineNoHistory() {
        PhotoCreateResult result = service.create(new Request().caption("  " + CAPTION + " ").build(), SALE_VIEWER);

        ListingPhoto stored = photos.stored().getFirst();
        assertEquals(1, photos.stored().size());
        assertEquals(LISTING, stored.listingId());
        assertEquals(SALE, stored.uploadedBy());
        assertEquals(uploadKey(900), stored.uploadKey());
        assertEquals(PHOTOGRAPHER, stored.photographerId());
        assertEquals(today.minusDays(5), stored.capturedOn());
        assertEquals(SpaceLabel.BEDROOM, stored.spaceLabel());
        assertEquals(CAPTION, stored.captionOrNull());
        assertEquals(SIZE, stored.sizeBytes());
        assertEquals(SHA256, stored.contentSha256());
        assertEquals(PhotoStatus.AWAITING_CONTENT, stored.status());
        assertFalse(stored.createdAt().isBefore(now));
        assertEquals(stored.createdAt().truncatedTo(ChronoUnit.MICROS), stored.createdAt());
        assertEquals(stored.createdAt().plus(Duration.ofMinutes(60)), stored.uploadDeadline());
        assertEquals(List.of(RevisionPhotoEntry.added(LISTING, 1, stored.id(), stored.createdAt())), photos.entries());
        assertEquals(new PhotoCreateResult(new ListingPhotoView(stored.id(), PhotoStatus.AWAITING_CONTENT,
                SpaceLabel.BEDROOM, CAPTION, today.minusDays(5), PHOTOGRAPHER, "Người Chụp", stored.createdAt(),
                stored.uploadDeadline(), SIZE, null, false, false), false), result);
        assertEquals(List.of(), photos.writtenHistory());
        assertEquals(List.of(), listings.writtenHistory());
        assertFalse(result.toString().contains(CAPTION));
    }

    @Test
    void create_locks_rowThenShareLockReviewThenUploader() {
        service.create(new Request().build(), SALE_VIEWER);

        assertEquals(List.of("lockRow", "findByUploadKey", "answerUnderShareLock", "review", "countLive",
                "lockUploader " + SALE, "countCreatedSince", "insert"), order);
    }

    /** ADR-013 decision 1, listing-publish BR-5; E06-S12 spec 4.2 rows 14a and 14b: after the details, before the limit. */
    @Test
    void create_duplicate_refusedAfterDetailsBeforeRecordLimit() {
        for (int number = 1; number <= 60; number++) {
            ListingPhoto stored = received(number, now.minusSeconds(number));
            photos.put(stored, removedMember(stored));
        }
        Request brokenDate = new Request().capturedOn(today.plusDays(2));

        surveyPhotos.add(SHA256);
        assertThrows(PhotoDetailsException.class, () -> service.create(brokenDate.build(), SALE_VIEWER));
        refused(ListingPhotoRefusedException.Reason.PHOTO_SAME_AS_SURVEY,
                () -> service.create(new Request().build(), SALE_VIEWER));

        surveyPhotos.clear();
        sameFileAtOtherProperty();
        assertThrows(PhotoDetailsException.class, () -> service.create(brokenDate.build(), SALE_VIEWER));
        refused(ListingPhotoRefusedException.Reason.PHOTO_SAME_AS_OTHER_PROPERTY,
                () -> service.create(new Request().build(), SALE_VIEWER));

        assertFalse(order.contains("insert"));
        assertEquals(61, photos.stored().size());
        // another file is no duplicate: the limit is what refuses it
        assertThrows(PhotoRateLimitedException.class,
                () -> service.create(new Request().sha256("b".repeat(64)).build(), SALE_VIEWER));
    }

    /** E06-S12 spec 4.2: the photo passed the check when it was recorded; the same request only reads it again. */
    @Test
    void create_replayOfPhotoNowDuplicate_answeredWithoutTheCheck() {
        PhotoCreateResult first = service.create(new Request().build(), SALE_VIEWER);
        surveyPhotos.add(SHA256);
        sameFileAtOtherProperty();
        int asked = photos.contentCalls().size();

        PhotoCreateResult again = service.create(new Request().build(), SALE_VIEWER);

        assertEquals(new PhotoCreateResult(first.photo(), true), again);
        assertEquals(asked, photos.contentCalls().size());
        assertEquals(List.of(), units.calls());
    }

    /** E06-S12 spec 5.5: only a receipt takes the content's lock and queues the work. */
    @Test
    void create_neitherLocksContentNorQueues() {
        service.create(new Request().build(), SALE_VIEWER);

        assertEquals(List.of("findUnitsHoldingContent"), photos.contentCalls());
        assertEquals(List.of(), jobs.calls());
    }

    // claim: spec 4.3 rows 8 to 15

    @Test
    void claim_notUploader_notFound() {
        assertAll(
                () -> notFound(() -> service.claimContent(new PhotoContentCommand(MALFORMED, photoId(1)), DECLARED,
                        SALE_VIEWER)),
                () -> notFound(() -> service.claimContent(new PhotoContentCommand(LISTING, MALFORMED), DECLARED,
                        SALE_VIEWER)),
                () -> notFound(() -> service.claimContent(new PhotoContentCommand(LISTING, null), DECLARED,
                        SALE_VIEWER)));
        assertEquals(List.of(), listings.calls());
        assertEquals(List.of(), order);

        stored(photo(1, OTHER_SALE.userId(), CAPTURED_ON, SpaceLabel.BEDROOM, now, null, null));
        notFound(() -> service.claimContent(CONTENT, DECLARED, SALE_VIEWER));
        notFound(() -> service.claimContent(CONTENT, DECLARED, OTHER_SALE));
        notFound(() -> service.claimContent(new PhotoContentCommand(LISTING, photoId(9)), DECLARED, SALE_VIEWER));
        listings.put(listing(OTHER_LISTING, ListingState.UNPUBLISHED, draft(1)));
        ListingPhoto mine = stored(awaiting(2, now));
        notFound(() -> service.claimContent(new PhotoContentCommand(OTHER_LISTING, mine.id()), DECLARED, SALE_VIEWER));
        ListingPhoto removed = awaiting(3, now);
        photos.put(removed, removedMember(removed));
        notFound(() -> service.claimContent(new PhotoContentCommand(LISTING, removed.id()), DECLARED, SALE_VIEWER));
        assertNoClaim();
    }

    @Test
    void claim_archivedRowLockLostOrNotDraft_409InOrder() {
        stored(awaiting(1, now));
        rights.standing(standing(true, SALE));
        archived(() -> service.claimContent(CONTENT, DECLARED, SALE_VIEWER));
        notFound(() -> service.claimContent(new PhotoContentCommand(LISTING, photoId(9)), DECLARED, SALE_VIEWER));

        rights.standing(standing(false, SALE));
        listings.rowGone = true;
        assertThrows(ListingChangedException.class, () -> service.claimContent(CONTENT, DECLARED, SALE_VIEWER));
        listings.rowGone = false;

        listings.whileWaiting = () -> submitted(listings);
        notDraft(() -> service.claimContent(CONTENT, DECLARED, SALE_VIEWER));
        assertNoClaim();
    }

    @Test
    void claim_receivedExpiredOrInProgress_409() {
        ContentHeaders wrong = new ContentHeaders(SIZE + 1, SHA256);
        stored(received(1, now.minusSeconds(120)));
        stored(awaiting(2, now.minus(Duration.ofMinutes(60))));
        stored(claimed(3, now.minusSeconds(120), TOKEN, now.plus(Duration.ofMinutes(5))));
        stored(claimed(4, now.minus(Duration.ofMinutes(61)), TOKEN, now.plus(Duration.ofMinutes(5))));

        // each before the headers are compared (rows 10 to 12 before row 13)
        refused(ListingPhotoRefusedException.Reason.MEDIA_CONTENT_ALREADY_RECEIVED,
                () -> service.claimContent(content(1), wrong, SALE_VIEWER));
        refused(ListingPhotoRefusedException.Reason.MEDIA_UPLOAD_EXPIRED,
                () -> service.claimContent(content(2), wrong, SALE_VIEWER));
        refused(ListingPhotoRefusedException.Reason.MEDIA_UPLOAD_IN_PROGRESS,
                () -> service.claimContent(content(3), wrong, SALE_VIEWER));
        refused(ListingPhotoRefusedException.Reason.MEDIA_UPLOAD_EXPIRED,
                () -> service.claimContent(content(4), wrong, SALE_VIEWER));
        assertNoClaim();
    }

    /** E06-S12 spec 3.6: what the processing made of the bytes changes nothing, they arrived. */
    @Test
    void claim_finishedPhoto_alreadyReceived() {
        stored(finished(1, PhotoStatus.READY, null, now.minusSeconds(600)));
        stored(finished(2, PhotoStatus.REJECTED, PhotoRejectionReason.UNREADABLE, now.minusSeconds(600)));
        stored(finished(3, PhotoStatus.FAILED, null, now.minus(Duration.ofHours(3))));

        for (int number = 1; number <= 3; number++) {
            PhotoContentCommand content = content(number);
            refused(ListingPhotoRefusedException.Reason.MEDIA_CONTENT_ALREADY_RECEIVED,
                    () -> service.claimContent(content, DECLARED, SALE_VIEWER));
        }
        assertNoClaim();
    }

    @Test
    void claim_lengthOrDigestMismatchWithRecord_400() {
        stored(awaiting(1, now));
        rights.review(review(false, false));
        String otherDigest = "b".repeat(64);

        for (Map.Entry<ContentHeaders, String> mismatch : List.of(
                Map.entry(new ContentHeaders(SIZE - 1, otherDigest), "Content-Length"),
                Map.entry(new ContentHeaders(SIZE + 1, SHA256), "Content-Length"),
                Map.entry(new ContentHeaders(SIZE, otherDigest), "Content-Digest"))) {
            PhotoRequestMalformedException malformed = assertThrows(PhotoRequestMalformedException.class,
                    () -> service.claimContent(CONTENT, mismatch.getKey(), SALE_VIEWER));
            assertEquals(mismatch.getValue(), malformed.getField());
            assertFalse(malformed.isUnsupportedMediaType());
        }
        assertNoClaim();
    }

    @Test
    void claim_permissionOff_409() {
        stored(awaiting(1, now));
        stored(photo(2, SALE, CAPTURED_ON, SpaceLabel.EXTERIOR, now, null, null));
        rights.review(review(false, false));
        refused(ListingPhotoRefusedException.Reason.PHOTO_PERMISSION_OFF,
                () -> service.claimContent(CONTENT, DECLARED, SALE_VIEWER));

        rights.review(review(true, false));
        refused(ListingPhotoRefusedException.Reason.EXTERIOR_PERMISSION_OFF,
                () -> service.claimContent(content(2), DECLARED, SALE_VIEWER));
        assertNoClaim();
        service.claimContent(CONTENT, DECLARED, SALE_VIEWER);
    }

    @Test
    void claim_threeLiveClaims_rateLimitedBodies() {
        stored(awaiting(1, now));
        stored(claimed(2, now.minusSeconds(60), "TOKEN-2", now.plusSeconds(300)));
        stored(claimed(3, now.minusSeconds(60), "TOKEN-3", now.plusSeconds(90)));
        stored(claimed(4, now.minusSeconds(60), "TOKEN-4", now.minusSeconds(1)));
        ListingPhoto lastFree = stored(awaiting(5, now));
        service.claimContent(new PhotoContentCommand(LISTING, lastFree.id()), DECLARED, SALE_VIEWER);
        order.clear();

        PhotoRateLimitedException limited = assertThrows(PhotoRateLimitedException.class,
                () -> service.claimContent(CONTENT, DECLARED, SALE_VIEWER));

        assertEquals("bodies", limited.getField());
        assertTrue(limited.getRetryAfterSeconds() >= 60 && limited.getRetryAfterSeconds() <= 90,
                () -> "seconds until the first claim ends: " + limited.getRetryAfterSeconds());
        assertNull(photos.stored(photoId(1)).orElseThrow().claimTokenOrNull());
        assertFalse(order.contains("claim"));
    }

    @Test
    void claim_valid_tokenFifteenMinutesBodyDeadlineTen() {
        // a claim that ended is replaced, so an upload cut off may be sent again
        stored(claimed(1, now.minusSeconds(1200), TOKEN, now.minusSeconds(1)));

        ContentClaim claim = service.claimContent(CONTENT, DECLARED, SALE_VIEWER);

        ListingPhoto photo = photos.stored(photoId(1)).orElseThrow();
        assertEquals(photoId(1), claim.photoId());
        assertEquals(claim.token(), photo.claimTokenOrNull());
        assertFalse(TOKEN.equals(claim.token()));
        assertEquals(claim.bodyDeadline().plus(Duration.ofMinutes(5)), photo.claimedUntilOrNull());
        assertFalse(claim.bodyDeadline().isBefore(now.plus(Duration.ofMinutes(10))));
        assertEquals(PhotoStatus.AWAITING_CONTENT, photo.status());
        assertEquals(List.of(), photos.writtenHistory());
        assertEquals(List.of("lockRow", "findInListing", "findFirstMembership", "answerUnderShareLock", "review",
                "lockUploader " + SALE, "countLiveClaims", "claim"), order);
    }

    // commit and release: spec 4.3 rows 19 to 22

    @Test
    void commit_tokenMoved_409() {
        stored(claimed(1, now, "TOKEN-2", now.plusSeconds(900)));
        refused(ListingPhotoRefusedException.Reason.MEDIA_UPLOAD_IN_PROGRESS, this::commit);

        // another upload of the photo may have finished meanwhile: this one's claim is over just the same
        stored(received(2, now));
        refused(ListingPhotoRefusedException.Reason.MEDIA_UPLOAD_IN_PROGRESS,
                () -> service.commitContent(content(2), TOKEN, OBJECT, now, SALE_VIEWER));
        assertNotReceived();
    }

    @Test
    void commit_membershipGoneOrNotDrafter_notFoundObjectToDelete() {
        ListingPhoto photo = claimed(1, now, TOKEN, now.plusSeconds(900));
        photos.put(photo, removedMember(photo));
        notFound(this::commit);

        stored(claimed(2, now, TOKEN, now.plusSeconds(900)));
        rights.standing(standing(false, OTHER_SALE.userId()));
        notFound(() -> service.commitContent(content(2), TOKEN, OBJECT, now, SALE_VIEWER));
        assertNotReceived();
        assertEquals(TOKEN, photos.stored(photoId(2)).orElseThrow().claimTokenOrNull());
    }

    @Test
    void commit_archivedOrRowLockLost_409ObjectToDelete() {
        stored(claimed(1, now, TOKEN, now.plusSeconds(900)));
        rights.standing(standing(true, SALE));
        archived(this::commit);

        rights.standing(standing(false, SALE));
        listings.rowGone = true;
        assertThrows(ListingChangedException.class, this::commit);
        assertNotReceived();
    }

    @Test
    void commit_notDraftOrPermissionOff_refusedObjectToDelete() {
        stored(claimed(1, now, TOKEN, now.plusSeconds(900)));
        stored(photo(2, SALE, CAPTURED_ON, SpaceLabel.EXTERIOR, now, TOKEN, now.plusSeconds(900)));
        rights.review(review(false, false));
        refused(ListingPhotoRefusedException.Reason.PHOTO_PERMISSION_OFF, this::commit);
        rights.review(review(true, false));
        refused(ListingPhotoRefusedException.Reason.EXTERIOR_PERMISSION_OFF,
                () -> service.commitContent(content(2), TOKEN, OBJECT, now, SALE_VIEWER));

        listings.whileWaiting = () -> submitted(listings);
        notDraft(this::commit);
        assertNotReceived();
    }

    @Test
    void commit_receiptDateLeavesWindow_capturedOnRefused() {
        stored(claimed(1, now, TOKEN, now.plusSeconds(900)));
        // 60 days after the capture date in Vietnam ends at 17:00 UTC of that day
        Instant windowEnd = CAPTURED_ON.plusDays(60).atTime(17, 0).toInstant(ZoneOffset.UTC);
        Instant captureDayStart = CAPTURED_ON.minusDays(1).atTime(17, 0).toInstant(ZoneOffset.UTC);

        PhotoDetailsException late = assertThrows(PhotoDetailsException.class,
                () -> service.commitContent(CONTENT, TOKEN, OBJECT, windowEnd, SALE_VIEWER));
        assertEquals(List.of(PhotoViolation.capturedOn(PhotoRule.TOO_EARLY)), late.violations());
        PhotoDetailsException early = assertThrows(PhotoDetailsException.class, () -> service.commitContent(CONTENT,
                TOKEN, OBJECT, captureDayStart.minus(1, ChronoUnit.MICROS), SALE_VIEWER));
        assertEquals(List.of(PhotoViolation.capturedOn(PhotoRule.IN_FUTURE)), early.violations());
        assertNotReceived();

        service.commitContent(CONTENT, TOKEN, OBJECT, windowEnd.minus(1, ChronoUnit.MICROS), SALE_VIEWER);
        assertEquals(PhotoStatus.RECEIVED, photos.stored(photoId(1)).orElseThrow().status());
    }

    @Test
    void commit_valid_receivedOnePhotoAddedRow() {
        // the claim ended and the deadline passed while the bytes came; nobody replaced the claim (spec 3.5)
        Instant receivedAt = CAPTURED_ON.plusDays(2).atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant createdAt = receivedAt.minus(Duration.ofMinutes(70));
        stored(claimed(1, createdAt, TOKEN, receivedAt.minusSeconds(1)));

        PhotoContentResult result = service.commitContent(CONTENT, TOKEN, OBJECT, receivedAt, SALE_VIEWER);

        ListingPhoto photo = photos.stored(photoId(1)).orElseThrow();
        assertEquals(PhotoStatus.RECEIVED, photo.status());
        assertEquals(receivedAt, photo.receivedAtOrNull());
        assertEquals(OBJECT, photo.quarantineKeyOrNull());
        assertNull(photo.claimTokenOrNull());
        // this receipt lies weeks back, so the answer calls its processing delayed
        assertEquals(new PhotoContentResult(new ListingPhotoView(photoId(1), PhotoStatus.RECEIVED, SpaceLabel.BEDROOM,
                null, CAPTURED_ON, SALE, "Sale Một", createdAt, null, SIZE, null, true, false)), result);
        assertEquals(1, photos.writtenHistory().size());
        ListingHistoryEntry row = photos.writtenHistory().getFirst();
        assertEquals(new ListingHistoryEntry(row.id(), ListingHistoryAction.PHOTO_ADDED, 1, SALE, receivedAt), row);
        assertEquals(List.of("lockRow", "findInListing", "findFirstMembership", "answerUnderShareLock", "review",
                "markReceived"), order);
        // the photographer was checked at the create; an account closed since does not stop the receipt
        assertEquals(List.of(), photographers.asked());
    }

    /** E06-S12 spec 4.3 rows 21a and 21b: another listing may have received the file since the create. */
    @Test
    void commit_duplicate_refusedNothingWritten() {
        stored(claimed(1, ARRIVED.minusSeconds(600), TOKEN, ARRIVED.plusSeconds(300)));
        Instant windowEnd = CAPTURED_ON.plusDays(60).atTime(17, 0).toInstant(ZoneOffset.UTC);

        surveyPhotos.add(SHA256);
        assertThrows(PhotoDetailsException.class,
                () -> service.commitContent(CONTENT, TOKEN, OBJECT, windowEnd, SALE_VIEWER));
        refused(ListingPhotoRefusedException.Reason.PHOTO_SAME_AS_SURVEY,
                () -> service.commitContent(CONTENT, TOKEN, OBJECT, ARRIVED, SALE_VIEWER));

        surveyPhotos.clear();
        sameFileAtOtherProperty();
        assertThrows(PhotoDetailsException.class,
                () -> service.commitContent(CONTENT, TOKEN, OBJECT, windowEnd, SALE_VIEWER));
        refused(ListingPhotoRefusedException.Reason.PHOTO_SAME_AS_OTHER_PROPERTY,
                () -> service.commitContent(CONTENT, TOKEN, OBJECT, ARRIVED, SALE_VIEWER));

        assertNotReceived();
        assertFalse(order.contains("markReceived"));
        assertEquals(List.of(), jobs.calls());
    }

    /** E06-S12 spec 5.5: what two uploads of one file decide is decided behind the lock of its hash. */
    @Test
    void commit_accepted_lockThenChecksThenReceiptThenJob() {
        List<String> steps = new ArrayList<>();
        InMemoryListingPhotoRepository recorded = new InMemoryListingPhotoRepository(steps) {
            @Override
            public void lockContent(String contentSha256) {
                steps.add("lockContent " + contentSha256);
            }

            @Override
            public List<String> findUnitsHoldingContent(String contentSha256, String exceptUnitId) {
                steps.add("units " + contentSha256 + " but " + exceptUnitId);
                return super.findUnitsHoldingContent(contentSha256, exceptUnitId);
            }
        };
        ListingPhoto photo = claimed(1, ARRIVED.minusSeconds(600), TOKEN, ARRIVED.plusSeconds(300));
        recorded.put(photo, member(photo));
        InMemoryListingPhotoJobRepository queue = new InMemoryListingPhotoJobRepository(steps);
        ListingPhotoDuplicates duplicates = new ListingPhotoDuplicates(recorded, sha256 -> {
            steps.add("survey " + sha256);
            return false;
        }, units);
        ListingPhotoCommandService recordedService = new ListingPhotoCommandService(listings, recorded, queue, duplicates,
                rights, photographers, staff, this::generateId, settings(true), gate,
                NoLockWaits.transaction(), new NoLockWaits());

        recordedService.commitContent(CONTENT, TOKEN, OBJECT, ARRIVED, SALE_VIEWER);

        assertEquals(List.of("findInListing", "findFirstMembership", "lockContent " + SHA256, "survey " + SHA256,
                "units " + SHA256 + " but " + UNIT, "markReceived", "enqueue"), steps);
        assertEquals(Optional.of(new InMemoryListingPhotoJobRepository.Job(photoId(1), SALE, true, 0, 0, ARRIVED, null,
                null, null, null)), queue.job(photoId(1)));
    }

    @Test
    void release_otherToken_noChange() {
        stored(claimed(1, now, TOKEN, now.plusSeconds(900)));

        service.releaseContentClaim(photoId(1), "TOKEN-2");
        assertEquals(TOKEN, photos.stored(photoId(1)).orElseThrow().claimTokenOrNull());
        service.releaseContentClaim(photoId(9), TOKEN);

        service.releaseContentClaim(photoId(1), TOKEN);
        assertNull(photos.stored(photoId(1)).orElseThrow().claimTokenOrNull());
        assertEquals(List.of("release", "release", "release"), order);
        assertEquals(List.of(), listings.calls());
    }

    // settle: what a commit that did not answer left (E06-S12 spec 5.5, SV-387)

    @Test
    void settle_photoHoldsTheKey_trueNothingWritten() {
        ListingPhoto received = stored(received(1, now.minusSeconds(600)));
        ListingPhoto finished = stored(finished(2, PhotoStatus.READY, null, now.minusSeconds(600)));
        // who is in charge now does not matter: the question is only what the row holds
        rights.standing(standing(true, OTHER_SALE.userId()));

        for (ListingPhoto photo : List.of(received, finished)) {
            order.clear();

            assertTrue(service.settleContentClaim(LISTING, photo.id(), TOKEN, photo.quarantineKeyOrNull()));

            assertEquals(List.of("lockRow", "findInListing"), order);
        }
        assertEquals(0, standingsAsked());
    }

    @Test
    void settle_awaitingOrTakenOver_falseOnlyThisClaimReleased() {
        stored(claimed(1, now, TOKEN, now.plusSeconds(900)));
        stored(claimed(2, now, "TOKEN-2", now.plusSeconds(900)));
        ListingPhoto ofAnotherUpload = stored(received(3, now));

        for (int number = 1; number <= 3; number++) {
            assertFalse(service.settleContentClaim(LISTING, photoId(number), TOKEN, OBJECT));
        }

        ListingPhoto released = photos.stored(photoId(1)).orElseThrow();
        assertEquals(PhotoStatus.AWAITING_CONTENT, released.status());
        assertNull(released.claimTokenOrNull());
        assertEquals("TOKEN-2", photos.stored(photoId(2)).orElseThrow().claimTokenOrNull());
        assertEquals(ofAnotherUpload.quarantineKeyOrNull(),
                photos.stored(photoId(3)).orElseThrow().quarantineKeyOrNull());
        assertNotReceived();
    }

    @Test
    void settle_listingOrPhotoGone_false() {
        ListingPhoto photo = stored(received(1, now));

        assertFalse(service.settleContentClaim(LISTING, photoId(9), TOKEN, OBJECT));
        assertFalse(service.settleContentClaim(OTHER_LISTING, photo.id(), TOKEN, photo.quarantineKeyOrNull()));
        listings.rowGone = true;
        assertFalse(service.settleContentClaim(LISTING, photo.id(), TOKEN, photo.quarantineKeyOrNull()));
    }

    // remove: spec 4.4

    @Test
    void remove_notDrafter_notFound() {
        assertAll(
                () -> notFound(() -> service.remove(new PhotoRemoveCommand(MALFORMED, 1, photoId(1)), SALE_VIEWER)),
                () -> notFound(() -> service.remove(new PhotoRemoveCommand(LISTING, null, photoId(1)), SALE_VIEWER)),
                () -> notFound(() -> service.remove(new PhotoRemoveCommand(LISTING, 1, MALFORMED), SALE_VIEWER)),
                () -> notFound(() -> service.remove(new PhotoRemoveCommand(LISTING, 1, null), SALE_VIEWER)));
        assertEquals(List.of(), listings.calls());
        assertEquals(List.of(), order);

        stored(received(1, now));
        notFound(() -> service.remove(removal(1), OTHER_SALE));
        notFound(() -> service.remove(removal(9), SALE_VIEWER));
        notFound(() -> service.remove(new PhotoRemoveCommand(LISTING, 2, photoId(1)), SALE_VIEWER));
        ListingPhoto removed = received(2, now);
        photos.put(removed, removedMember(removed));
        notFound(() -> service.remove(removal(2), SALE_VIEWER));
        assertStillMember(1);
    }

    @Test
    void remove_archivedOrRowLockLost_409InOrder() {
        stored(received(1, now));
        rights.standing(standing(true, SALE));
        archived(() -> service.remove(removal(1), SALE_VIEWER));
        notFound(() -> service.remove(removal(9), SALE_VIEWER));

        rights.standing(standing(false, SALE));
        listings.rowGone = true;
        assertThrows(ListingChangedException.class, () -> service.remove(removal(1), SALE_VIEWER));
        assertStillMember(1);
    }

    @Test
    void remove_notDraft_409() {
        stored(claimed(1, now, TOKEN, now.plusSeconds(900)));
        listings.whileWaiting = () -> submitted(listings);

        notDraft(() -> service.remove(removal(1), SALE_VIEWER));
        assertStillMember(1);
    }

    @Test
    void remove_liveClaim_inProgress() {
        stored(claimed(1, now, TOKEN, now.plusSeconds(900)));
        stored(claimed(2, now.minusSeconds(1200), TOKEN, now.minusSeconds(1)));

        refused(ListingPhotoRefusedException.Reason.MEDIA_UPLOAD_IN_PROGRESS,
                () -> service.remove(removal(1), SALE_VIEWER));
        assertStillMember(1);
        service.remove(removal(2), SALE_VIEWER);
        assertTrue(photos.entries().get(1).removed());
    }

    @Test
    void remove_received_oneRemovedRow() {
        ListingPhoto photo = stored(received(1, now));

        service.remove(removal(1), SALE_VIEWER);

        RevisionPhotoEntry entry = photos.entries().getFirst();
        assertEquals(SALE, entry.removedByOrNull());
        assertFalse(entry.removedAtOrNull().isBefore(now));
        ListingPhoto after = photos.stored(photoId(1)).orElseThrow();
        assertEquals(PhotoStatus.RECEIVED, after.status());
        assertEquals(photo.quarantineKeyOrNull(), after.quarantineKeyOrNull());
        assertEquals(1, photos.writtenHistory().size());
        ListingHistoryEntry row = photos.writtenHistory().getFirst();
        assertEquals(new ListingHistoryEntry(row.id(), ListingHistoryAction.PHOTO_REMOVED, 1, SALE,
                entry.removedAtOrNull()), row);
        assertEquals(List.of("lockRow", "findMembership", "findInListing", "markRemoved"), order);
        notFound(() -> service.remove(removal(1), SALE_VIEWER));
        assertEquals(1, photos.writtenHistory().size());
    }

    /** E06-S12 spec 3.6: a photo that joined visibly leaves its row, whatever its processing made of it. */
    @Test
    void remove_finishedPhoto_oneRemovedRow() {
        List<ListingPhoto> each = List.of(stored(finished(1, PhotoStatus.READY, null, now.minusSeconds(600))),
                stored(finished(2, PhotoStatus.REJECTED, PhotoRejectionReason.UNREADABLE, now.minusSeconds(600))),
                stored(finished(3, PhotoStatus.FAILED, null, now.minusSeconds(600))));

        for (int number = 1; number <= 3; number++) {
            service.remove(removal(number), SALE_VIEWER);

            assertEquals(number, photos.writtenHistory().size(), each.get(number - 1).toString());
            ListingHistoryEntry row = photos.writtenHistory().getLast();
            assertEquals(new ListingHistoryEntry(row.id(), ListingHistoryAction.PHOTO_REMOVED, 1, SALE,
                    row.occurredAt()), row);
            assertEquals(each.get(number - 1).status(), photos.stored(photoId(number)).orElseThrow().status());
        }
        assertTrue(photos.entries().stream().allMatch(RevisionPhotoEntry::removed));
    }

    @Test
    void remove_awaiting_noHistory() {
        stored(awaiting(1, now));

        service.remove(removal(1), SALE_VIEWER);

        assertTrue(photos.entries().getFirst().removed());
        assertEquals(List.of(), photos.writtenHistory());
    }

    @Test
    void remove_permissionOff_stillAllowed() {
        stored(received(1, now));
        rights.review(review(false, false));

        serviceOver(photos, settings(false)).remove(removal(1), SALE_VIEWER);

        assertTrue(photos.entries().getFirst().removed());
        assertFalse(rights.calls().stream().anyMatch(call -> !call.startsWith("standings")));
    }

    // arrange: E06-S13 spec 4.1, 4.3, 5.7

    /** E06-S13 spec 5.7: the standing and the photos are read once and only behind the lock. */
    @Test
    void arrange_standing_askedOnceAfterTheRowLock() {
        stored(received(1, now.minusSeconds(600)));
        stored(awaiting(2, now));
        AtomicLong atTheLock = new AtomicLong(-1);
        listings.whileWaiting = () -> atTheLock.set(standingsAsked());

        service.arrange(arrangement(1, photoId(1), photoId(2), photoId(1)), SALE_VIEWER);

        assertEquals(0, atTheLock.get(), "asked before the row was held");
        assertEquals(1, standingsAsked());
        assertEquals(List.of("lockRow", "findMembers"), order);
        assertEquals(List.of(new PhotoArrangement(List.of(photoId(2), photoId(1)), photoId(1))), photos.arrangements());
        ListingHistoryEntry row = photos.writtenHistory().getFirst();
        assertEquals(List.of(new ListingHistoryEntry(row.id(), ListingHistoryAction.PHOTOS_ARRANGED, 1, SALE,
                row.occurredAt())), photos.writtenHistory());
    }

    /** listing BR-16: the lead was given to another Sale while the arrangement waited for the row. */
    @Test
    void arrange_assigneeChangedWhileWaiting_notFound() {
        stored(received(1, now.minusSeconds(600)));
        listings.whileWaiting = () -> rights.standing(standing(false, OTHER_SALE.userId()));

        notFound(() -> service.arrange(arrangement(1, photoId(1), photoId(1)), SALE_VIEWER));

        assertNothingArranged();
    }

    /** listing-publish US-9 AC-3: the agreement ended while the arrangement waited; an unknown revision comes first. */
    @Test
    void arrange_agreementEndedWhileWaiting_listingArchived() {
        stored(received(1, now.minusSeconds(600)));
        listings.whileWaiting = () -> rights.standing(standing(true, SALE));

        archived(() -> service.arrange(arrangement(1, photoId(1), photoId(1)), SALE_VIEWER));
        rights.standing(standing(false, SALE));
        notFound(() -> service.arrange(arrangement(2, photoId(1), photoId(1)), SALE_VIEWER));

        assertNothingArranged();
    }

    /** The listing was deleted while the arrangement waited: who asks still decides what they may read of it. */
    @Test
    void arrange_rowGoneAtTheLock_threeCallersThreeAnswers() {
        stored(received(1, now.minusSeconds(600)));
        listings.rowGone = true;
        Executable arrange = () -> service.arrange(arrangement(1, photoId(1), photoId(1)), SALE_VIEWER);

        listings.whileWaiting = () -> rights.standing(standing(false, OTHER_SALE.userId()));
        notFound(arrange);
        rights.standing(standing(false, SALE));
        listings.whileWaiting = () -> rights.standing(standing(true, SALE));
        archived(arrange);
        rights.standing(standing(false, SALE));
        listings.whileWaiting = () -> { };
        assertThrows(ListingChangedException.class, arrange);

        assertNothingArranged();
    }

    /**
     * brokerage-agreement E05-S12 spec S12-D10: each photo command asks E05 at one instant, the start of the command; the
     * three that need the photo permission ask three times.
     */
    @Test
    void rightsPort_oneRequest_oneInstant() {
        stored(received(4, now.minusSeconds(600)));
        OneInstant.assertOwn("arrange", rights,
                () -> service.arrange(arrangement(1, photoId(4), photoId(4)), SALE_VIEWER));
        assertEquals(1, rights.calls().size());

        photosOfEachCommand();
        List<Executable> commands = eachCommand();
        assertAll(
                () -> OneInstant.assertOwn("create", rights, commands.get(0)),
                () -> OneInstant.assertOwn("claimContent", rights, commands.get(1)),
                () -> OneInstant.assertOwn("commitContent", rights, commands.get(2)),
                () -> OneInstant.assertOwn("remove", rights, commands.get(3)));
        assertEquals(1 + 3 + 3 + 3 + 1, rights.calls().size());
    }

    /** E06-S13 spec 4.3: a photo that waits for its bytes may be the cover already, and every photo answer says so. */
    @Test
    void views_replayAndCommitOfTheCover_coverTrueNewPhotoFalse() {
        ListingPhoto cover = claimed(1, ARRIVED.minusSeconds(600), TOKEN, ARRIVED.plusSeconds(300));
        photos.put(cover, new RevisionPhotoEntry(LISTING, 1, cover.id(), cover.createdAt(), null, null, 1, true));

        assertTrue(service.commitContent(CONTENT, TOKEN, OBJECT, ARRIVED, SALE_VIEWER).photo().cover());
        PhotoCreateResult replayed = service.create(sameAs(cover), SALE_VIEWER);
        assertTrue(replayed.replayed());
        assertTrue(replayed.photo().cover());

        assertFalse(service.create(new Request().build(), SALE_VIEWER).photo().cover());
    }

    private ListingPhotoCommandService serviceOver(InMemoryListingPhotoRepository repository,
                                                   ListingPhotoSettings settings) {
        return new ListingPhotoCommandService(listings, repository, jobs, duplicatesOver(repository), rights,
                photographers, staff, this::generateId, settings, gate,
                NoLockWaits.transaction(), new NoLockWaits());
    }

    private ListingPhotoDuplicates duplicatesOver(InMemoryListingPhotoRepository repository) {
        return new ListingPhotoDuplicates(repository, surveyPhotos::contains, units);
    }

    /** The fixtures' file is a received photo of a listing for a unit of another property. */
    private void sameFileAtOtherProperty() {
        ListingPhoto elsewhere = receivedElsewhere(800, now.minusSeconds(600));
        photos.put(elsewhere, member(elsewhere));
        photos.unitOf(OTHER_LISTING, "01FARUNIT");
        units.placement(new UnitPlacementFacts(UNIT, null, "01PROPERTY"));
        units.placement(new UnitPlacementFacts("01FARUNIT", null, "01OTHERPROPERTY"));
    }

    private String generateId() {
        return "01ID" + nextId.incrementAndGet();
    }

    private ListingPhoto stored(ListingPhoto photo) {
        photos.put(photo, member(photo));
        return photo;
    }

    private void commit() {
        service.commitContent(CONTENT, TOKEN, OBJECT, now, SALE_VIEWER);
    }

    /** What {@link #eachCommand} works on: photo 1 awaits its upload, 2 is being uploaded, 3 is received. */
    private void photosOfEachCommand() {
        stored(awaiting(1, now));
        stored(claimed(2, ARRIVED.minusSeconds(600), TOKEN, ARRIVED.plusSeconds(300)));
        stored(received(3, now.minusSeconds(600)));
    }

    /** The four commands of the Sale, each valid on the photos of {@link #photosOfEachCommand}. */
    private List<Executable> eachCommand() {
        return List.of(() -> service.create(new Request().build(), SALE_VIEWER),
                () -> service.claimContent(CONTENT, DECLARED, SALE_VIEWER),
                () -> service.commitContent(content(2), TOKEN, OBJECT, ARRIVED, SALE_VIEWER),
                () -> service.remove(removal(3), SALE_VIEWER));
    }

    private long standingsAsked() {
        return rights.calls().stream().filter(call -> call.startsWith("standings")).count();
    }

    private static PhotoContentCommand content(int number) {
        return new PhotoContentCommand(LISTING, photoId(number));
    }

    private static PhotoRemoveCommand removal(int number) {
        return new PhotoRemoveCommand(LISTING, 1, photoId(number));
    }

    /** The photos in this order with this cover, for the revision of that number. */
    private static PhotoArrangeCommand arrangement(int revisionNo, String coverPhotoIdOrNull, String... photoIds) {
        return new PhotoArrangeCommand(LISTING, revisionNo,
                new PhotoArrangement(List.of(photoIds), coverPhotoIdOrNull));
    }

    private void assertNothingArranged() {
        assertEquals(List.of(), photos.arrangements());
        assertEquals(List.of(), photos.writtenHistory());
    }

    /** Another command submits revision 1 and commits while this one waits for the row. */
    private static void submitted(ContendedListings listings) {
        listings.whileWaiting = () -> { };
        Listing listing = listings.findForCommand(LISTING, 1).orElseThrow();
        listing.submit(1, DraftPhotos.NONE, RevisionFixtures.unitSnapshot(), "01HISTORY", SALE, RevisionFixtures.NOW);
        listings.update(listing);
    }

    private static PhotoCreateCommand sameAs(ListingPhoto photo) {
        return sameAs(photo, 1);
    }

    private static PhotoCreateCommand sameAs(ListingPhoto photo, int revisionNo) {
        return new PhotoCreateCommand(photo.listingId(), revisionNo, photo.uploadKey(), photo.photographerId(),
                photo.capturedOn(), photo.spaceLabel(), photo.captionOrNull(), true, true, true, photo.sizeBytes(),
                photo.contentSha256());
    }

    private void assertNothingSaved(int photosBefore) {
        assertEquals(photosBefore, photos.stored().size());
        assertEquals(photosBefore, photos.entries().size());
        assertEquals(List.of(), photos.writtenHistory());
    }

    /** No command wrote a photo, a membership or a history row. */
    private void assertNoWrite(List<RevisionPhotoEntry> membershipsBefore) {
        assertEquals(List.of(), order.stream()
                .filter(Set.of("insert", "claim", "markReceived", "markRemoved")::contains).toList());
        assertEquals(membershipsBefore, photos.entries());
        assertEquals(List.of(), photos.writtenHistory());
    }

    private void assertNoClaim() {
        assertFalse(order.contains("claim"));
        assertEquals(List.of(), photos.writtenHistory());
    }

    private void assertNotReceived() {
        assertTrue(photos.stored().stream().allMatch(photo -> !OBJECT.equals(photo.quarantineKeyOrNull())));
        assertEquals(List.of(), photos.writtenHistory());
    }

    private void assertStillMember(int number) {
        assertTrue(photos.entries().stream().filter(entry -> entry.photoId().equals(photoId(number)))
                .noneMatch(RevisionPhotoEntry::removed));
        assertEquals(List.of(), photos.writtenHistory());
    }

    private static void notFound(Executable command) {
        assertThrows(ListingNotFoundException.class, command);
    }

    private static void archived(Executable command) {
        ListingRefusedException refused = assertThrows(ListingRefusedException.class, command);
        assertEquals(ListingRefusedException.Reason.LISTING_ARCHIVED, refused.reason());
    }

    private static void notDraft(Executable command) {
        RevisionStateException refused = assertThrows(RevisionStateException.class, command);
        assertEquals(RevisionStateException.Reason.REVISION_NOT_DRAFT, refused.reason());
    }

    private static void keyReused(Executable command) {
        refused(ListingPhotoRefusedException.Reason.IDEMPOTENCY_KEY_REUSED, command);
    }

    private static void refused(ListingPhotoRefusedException.Reason reason, Executable command) {
        ListingPhotoRefusedException refused = assertThrows(ListingPhotoRefusedException.class, command);
        assertEquals(reason, refused.reason());
        assertEquals(409, refused.reason().status());
    }

    /** A valid create of a bedroom photo five days old, each value replaceable. */
    private final class Request {

        private String listingId = LISTING;
        private Integer revisionNo = 1;
        private String key = uploadKey(900);
        private String photographerId = PHOTOGRAPHER;
        private LocalDate capturedOn = today.minusDays(5);
        private SpaceLabel label = SpaceLabel.BEDROOM;
        private String caption;
        private long size = SIZE;
        private String sha256 = SHA256;

        private Request listing(String value) {
            listingId = value;
            return this;
        }

        private Request revision(Integer value) {
            revisionNo = value;
            return this;
        }

        private Request key(String value) {
            key = value;
            return this;
        }

        private Request photographer(String value) {
            photographerId = value;
            return this;
        }

        private Request capturedOn(LocalDate value) {
            capturedOn = value;
            return this;
        }

        private Request label(SpaceLabel value) {
            label = value;
            return this;
        }

        private Request caption(String value) {
            caption = value;
            return this;
        }

        private Request size(long value) {
            size = value;
            return this;
        }

        private Request sha256(String value) {
            sha256 = value;
            return this;
        }

        private PhotoCreateCommand build() {
            return new PhotoCreateCommand(listingId, revisionNo, key, photographerId, capturedOn, label, caption, true,
                    true, true, size, sha256);
        }
    }

    /** The listing row as another command leaves it while this one waits for its lock. */
    private final class ContendedListings extends InMemoryListingRepository {

        private boolean rowGone;
        private Runnable whileWaiting = () -> { };

        @Override
        public Optional<Long> lockRow(String listingId) {
            order.add("lockRow");
            return super.lockRow(listingId);
        }

        @Override
        protected Optional<Long> lockedVersion(String listingId) {
            whileWaiting.run();
            return rowGone ? Optional.empty() : super.lockedVersion(listingId);
        }
    }

    private final class OrderedRights extends StubAdvertisingRightPort {

        @Override
        public Optional<AdvertisingAnswerFacts> answerUnderShareLock(String unitId, String agreementId, Instant now) {
            order.add("answerUnderShareLock");
            return super.answerUnderShareLock(unitId, agreementId, now);
        }

        @Override
        public Optional<AdvertisingReviewFacts> review(String unitId, String agreementId, Instant now) {
            order.add("review");
            return super.review(unitId, agreementId, now);
        }
    }
}
