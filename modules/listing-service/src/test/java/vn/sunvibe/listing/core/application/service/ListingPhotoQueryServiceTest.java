package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.ListingPhotoView;
import vn.sunvibe.listing.core.application.query.PhotographersView;
import vn.sunvibe.listing.core.application.query.RevisionPhotosView;
import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings;
import vn.sunvibe.listing.core.application.shared.PhotoIntakeGate;
import vn.sunvibe.listing.core.application.shared.external.account.StaffDirectoryPort;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryPhotoIntakeHealthRepository;
import vn.sunvibe.listing.core.testsupport.OneInstant;
import vn.sunvibe.listing.core.testsupport.RecordingPhotographerDirectoryPort;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.CAPTURED_ON;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.LISTING;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.OTHER_LISTING;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.OTHER_SALE;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.SALE;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.SALE_VIEWER;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.SIZE;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.awaiting;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.claimed;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.finished;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.listing;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.member;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.photoId;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.received;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.removedMember;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.review;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.settings;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.standing;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.draft;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.pending;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.withStatus;

/**
 * A revision's photos and the photographers to choose from (listing-publish US-3, listing BR-5, BR-16; E06-S11 spec 4.5,
 * 4.6), with fakes. The clock is the real one, so stored times are set around it.
 */
class ListingPhotoQueryServiceTest {

    private static final String MALFORMED = "not-an-id";

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
    private final InMemoryListingRepository listings = new InMemoryListingRepository();
    private final InMemoryListingPhotoRepository photos = new InMemoryListingPhotoRepository();
    private final StubAdvertisingRightPort rights = new StubAdvertisingRightPort();
    private final RecordingPhotographerDirectoryPort photographers = new RecordingPhotographerDirectoryPort()
            .with("01ZOE", "Ánh").with(SALE, "Bình").with("01ALPHA", "Ánh");
    private final List<List<String>> namesAsked = new ArrayList<>();
    private final StaffDirectoryPort staff = ids -> {
        namesAsked.add(List.copyOf(ids));
        return ids.contains(SALE) ? Map.of(SALE, "Bình") : Map.of();
    };
    private final InMemoryPhotoIntakeHealthRepository health = new InMemoryPhotoIntakeHealthRepository();
    private final PhotoIntakeGate gate = new PhotoIntakeGate(health);
    private final ListingPhotoQueryService service = serviceWith(settings(true));

    @BeforeEach
    void draftOfTheSaleWithInteriorPermission() {
        listings.put(listing(LISTING, ListingState.UNPUBLISHED, draft(1)));
        rights.standing(standing(false, SALE));
        rights.review(review(true, false));
    }

    @Test
    void revisionPhotos_draft_liveMembersInOrder() {
        Instant first = now.minus(Duration.ofMinutes(90));
        ListingPhoto uploading = stored(claimed(5, first, "TOKEN-5", now.plusSeconds(300)));
        ListingPhoto received = stored(received(4, now.minus(Duration.ofMinutes(30))));
        ListingPhoto sameTime = stored(awaiting(3, now.minus(Duration.ofMinutes(30))));
        stored(awaiting(2, first));
        ListingPhoto removed = received(1, first);
        photos.put(removed, removedMember(removed));

        RevisionPhotosView view = service.revisionPhotos(LISTING, 1, SALE_VIEWER);

        assertEquals(1, view.revisionNo());
        assertEquals(List.of(uploading.id(), sameTime.id(), received.id()),
                view.photos().stream().map(ListingPhotoView::photoId).toList());
        assertEquals(new ListingPhotoView(photoId(3), PhotoStatus.AWAITING_CONTENT, SpaceLabel.BEDROOM, null,
                CAPTURED_ON, SALE, "Bình", sameTime.createdAt(), sameTime.uploadDeadline(), SIZE, null, false, false),
                view.photos().get(1));
        assertEquals(new ListingPhotoView(photoId(4), PhotoStatus.RECEIVED, SpaceLabel.BEDROOM, null, CAPTURED_ON, SALE,
                "Bình", received.createdAt(), null, SIZE, null, true, false), view.photos().get(2));
        assertEquals(List.of(List.of(SALE)), namesAsked);
    }

    /** E06-S12 spec 4.1: the reason exactly for a rejected photo, no deadline and no delay once the work is over. */
    @Test
    void revisionPhotos_eachFinishedStatus_reasonAndNoDeadline() {
        Instant created = now.minus(Duration.ofMinutes(30));
        stored(finished(1, PhotoStatus.READY, null, created));
        stored(finished(2, PhotoStatus.REJECTED, PhotoRejectionReason.MOTION_PHOTO, created));
        stored(finished(3, PhotoStatus.FAILED, null, created));

        List<ListingPhotoView> shown = service.revisionPhotos(LISTING, 1, SALE_VIEWER).photos();

        assertEquals(List.of(
                new ListingPhotoView(photoId(1), PhotoStatus.READY, SpaceLabel.BEDROOM, null, CAPTURED_ON, SALE, "Bình",
                        created, null, SIZE, null, false, false),
                new ListingPhotoView(photoId(2), PhotoStatus.REJECTED, SpaceLabel.BEDROOM, null, CAPTURED_ON, SALE,
                        "Bình", created, null, SIZE, PhotoRejectionReason.MOTION_PHOTO, false, false),
                new ListingPhotoView(photoId(3), PhotoStatus.FAILED, SpaceLabel.BEDROOM, null, CAPTURED_ON, SALE,
                        "Bình", created, null, SIZE, null, false, false)), shown);
    }

    /** E06-S12 spec 3.3: a photo received three minutes ago is said to take longer; a younger one is not. */
    @Test
    void revisionPhotos_receivedThreeMinutes_delayed() {
        stored(received(1, now.minusSeconds(60 + 180)));
        stored(received(2, now.minusSeconds(60 + 60)));
        stored(awaiting(3, now.minus(Duration.ofMinutes(30))));

        Map<String, Boolean> delayed = service.revisionPhotos(LISTING, 1, SALE_VIEWER).photos().stream()
                .collect(Collectors.toMap(ListingPhotoView::photoId, ListingPhotoView::processingDelayed));

        assertEquals(Map.of(photoId(1), true, photoId(2), false, photoId(3), false), delayed);
    }

    /** E06-S12 spec 3.6: from the submission on, every photo whose bytes arrived belongs to the revision. */
    @Test
    void revisionPhotos_submittedRevision_everyPhotoWithBytes() {
        InMemoryListingRepository submitted = new InMemoryListingRepository();
        submitted.put(listing(LISTING, ListingState.UNPUBLISHED, pending(1)));
        stored(received(1, now.minusSeconds(900)));
        stored(finished(2, PhotoStatus.READY, null, now.minusSeconds(800)));
        stored(finished(3, PhotoStatus.REJECTED, PhotoRejectionReason.ANIMATED, now.minusSeconds(700)));
        stored(finished(4, PhotoStatus.FAILED, null, now.minusSeconds(600)));
        stored(awaiting(5, now.minusSeconds(500)));

        RevisionPhotosView view = new ListingPhotoQueryService(submitted, photos, rights, photographers, staff,
                settings(true), gate).revisionPhotos(LISTING, 1, SALE_VIEWER);

        assertEquals(List.of(photoId(1), photoId(2), photoId(3), photoId(4)),
                view.photos().stream().map(ListingPhotoView::photoId).toList());
    }

    @Test
    void revisionPhotos_submitted_receivedMembersOnly() {
        List<ListingRevision> others = List.of(pending(1), withStatus(1, RevisionStatus.APPROVED),
                withStatus(1, RevisionStatus.LIVE), withStatus(1, RevisionStatus.CANCELLED));
        ListingPhoto received = stored(received(1, now.minusSeconds(600)));
        stored(awaiting(2, now.minusSeconds(500)));
        ListingPhoto removed = received(3, now.minusSeconds(400));
        photos.put(removed, removedMember(removed));

        for (ListingRevision revision : others) {
            InMemoryListingRepository submitted = new InMemoryListingRepository();
            submitted.put(listing(LISTING, ListingState.UNPUBLISHED, revision));
            RevisionPhotosView view = new ListingPhotoQueryService(submitted, photos, rights, photographers, staff,
                    settings(true), gate).revisionPhotos(LISTING, 1, SALE_VIEWER);

            assertEquals(List.of(received.id()), view.photos().stream().map(ListingPhotoView::photoId).toList(),
                    revision.status().name());
            assertFalse(view.mayUpload(), revision.status().name());
        }
    }

    @Test
    void revisionPhotos_consentLimitMayUpload() {
        RevisionPhotosView open = service.revisionPhotos(LISTING, 1, SALE_VIEWER);
        assertEquals(new RevisionPhotosView(1, List.of(), true, false, true, 20, true, false, true), open);
        assertTrue(rights.calls().stream().noneMatch(call -> call.startsWith("answerUnderShareLock")));

        ListingViewer leaderNotDrafter = new ListingViewer("01LEADER", Set.of("ROLE_SALE_LEADER"));
        assertEquals(new RevisionPhotosView(1, List.of(), true, false, true, 20, false, false, true),
                service.revisionPhotos(LISTING, 1, leaderNotDrafter));
        assertFalse(serviceWith(settings(false)).revisionPhotos(LISTING, 1, SALE_VIEWER).mayUpload());

        rights.review(review(false, false));
        assertEquals(new RevisionPhotosView(1, List.of(), false, false, true, 20, false, false, true),
                service.revisionPhotos(LISTING, 1, SALE_VIEWER));
        StubAdvertisingRightPort silent = new StubAdvertisingRightPort();
        silent.standing(standing(false, SALE));
        assertEquals(new RevisionPhotosView(1, List.of(), false, false, false, 20, false, false, true),
                new ListingPhotoQueryService(listings, photos, silent, photographers, staff, settings(true), gate)
                        .revisionPhotos(LISTING, 1, SALE_VIEWER));

        rights.review(review(true, true));
        for (int number = 1; number <= 19; number++) {
            stored(received(number, now.minusSeconds(600 + number)));
        }
        stored(awaiting(21, now.minus(Duration.ofMinutes(61))));
        RevisionPhotosView nineteen = service.revisionPhotos(LISTING, 1, SALE_VIEWER);
        assertEquals(19, nineteen.photos().size());
        assertTrue(nineteen.exterior());
        assertTrue(nineteen.mayUpload());
        stored(awaiting(20, now));
        RevisionPhotosView full = service.revisionPhotos(LISTING, 1, SALE_VIEWER);
        assertEquals(20, full.photos().size());
        assertFalse(full.mayUpload());
    }

    /** E06-S13 spec 4.3: E05 without an answer for the pair is no right to advertise. */
    @Test
    void revisionPhotos_noAnswerOfE05_advertisingAllowedFalse() {
        assertTrue(service.revisionPhotos(LISTING, 1, SALE_VIEWER).advertisingAllowed());
        StubAdvertisingRightPort silent = new StubAdvertisingRightPort();
        silent.standing(standing(false, SALE));

        RevisionPhotosView view = new ListingPhotoQueryService(listings, photos, silent, photographers, staff,
                settings(true), gate).revisionPhotos(LISTING, 1, SALE_VIEWER);

        assertFalse(view.advertisingAllowed());
    }

    /** E06-S13 spec 4.3: a pause is worth a word only where uploads are on; nobody uploads while they are off. */
    @Test
    void revisionPhotos_uploadsOffAndPaused_intakePausedFalse() {
        health.paused(PhotoPauseReason.STORE, now.minusSeconds(60));

        RevisionPhotosView on = service.revisionPhotos(LISTING, 1, SALE_VIEWER);
        assertTrue(on.intakePaused());
        assertFalse(on.mayUpload());

        RevisionPhotosView off = serviceWith(settings(false)).revisionPhotos(LISTING, 1, SALE_VIEWER);
        assertFalse(off.intakePaused());
        assertFalse(off.mayUpload());
    }

    @Test
    void revisionPhotos_outOfScopeOrUnknown_notFound() {
        assertAll(
                () -> notFound(() -> service.revisionPhotos(MALFORMED, 1, SALE_VIEWER)),
                () -> notFound(() -> service.revisionPhotos(null, 1, SALE_VIEWER)),
                () -> notFound(() -> service.revisionPhotos(LISTING, null, SALE_VIEWER)));
        assertEquals(List.of(), listings.calls());

        notFound(() -> service.revisionPhotos(LISTING, 1, OTHER_SALE));
        notFound(() -> service.revisionPhotos(OTHER_LISTING, 1, SALE_VIEWER));
        notFound(() -> service.revisionPhotos(LISTING, 2, SALE_VIEWER));
        assertEquals(List.of(), photos.calls());

        for (String role : List.of("ROLE_SALE_LEADER", "ROLE_SALES_MANAGER", "ROLE_ADMIN", "ROLE_LISTING_REVIEWER")) {
            ListingViewer reader = new ListingViewer("01READER", Set.of(role));
            assertFalse(service.revisionPhotos(LISTING, 1, reader).mayUpload(), role);
        }
    }

    @Test
    void photographers_drafterOnly_listInDirectoryOrder() {
        assertEquals(new PhotographersView(List.of(new PhotographersView.Item("01ZOE", "Ánh"),
                        new PhotographersView.Item(SALE, "Bình"), new PhotographersView.Item("01ALPHA", "Ánh"))),
                service.photographers(LISTING, SALE_VIEWER));

        listings.put(listing("01JLISTING0000000000000003", ListingState.UNPUBLISHED, draft(1)));
        notFound(() -> service.photographers(MALFORMED, SALE_VIEWER));
        notFound(() -> service.photographers(null, SALE_VIEWER));
        notFound(() -> service.photographers(OTHER_LISTING, SALE_VIEWER));
        notFound(() -> service.photographers(LISTING, OTHER_SALE));
        for (String role : List.of("ROLE_SALE_LEADER", "ROLE_SALES_MANAGER", "ROLE_ADMIN", "ROLE_LISTING_REVIEWER")) {
            notFound(() -> service.photographers(LISTING, new ListingViewer("01READER", Set.of(role))));
        }
        notFound(() -> service.photographers(LISTING, new ListingViewer(SALE, Set.of("ROLE_ADMIN"))));
    }

    /** brokerage-agreement E05-S12 spec S12-D10: each read asks E05 at one instant, the start of the read. */
    @Test
    void rightsPort_oneRequest_oneInstant() {
        assertAll(
                () -> OneInstant.assertOwn("revisionPhotos", rights,
                        () -> service.revisionPhotos(LISTING, 1, SALE_VIEWER)),
                () -> OneInstant.assertOwn("photographers", rights, () -> service.photographers(LISTING, SALE_VIEWER)));
        assertEquals(2 + 1, rights.calls().size());
    }

    @Test
    void views_text_noCaptionOrName() {
        stored(received(1, now.minusSeconds(600)));

        String photo = service.revisionPhotos(LISTING, 1, SALE_VIEWER).toString();
        String names = service.photographers(LISTING, SALE_VIEWER).toString();

        assertTrue(photo.contains(photoId(1)));
        assertFalse(photo.contains("Bình"));
        assertFalse(names.contains("Bình"));
    }

    private ListingPhotoQueryService serviceWith(ListingPhotoSettings settings) {
        return new ListingPhotoQueryService(listings, photos, rights, photographers, staff, settings, gate);
    }

    private ListingPhoto stored(ListingPhoto photo) {
        photos.put(photo, member(photo));
        return photo;
    }

    private static void notFound(Executable read) {
        assertThrows(ListingNotFoundException.class, read);
    }
}
