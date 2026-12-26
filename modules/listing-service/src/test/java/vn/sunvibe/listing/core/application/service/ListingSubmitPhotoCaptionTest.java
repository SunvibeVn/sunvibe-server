package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.command.RevisionSubmitCommand;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.exception.ListingRefusedException;
import vn.sunvibe.listing.core.application.query.RevisionCommandResult;
import vn.sunvibe.listing.core.application.shared.external.property.UnitProfileFacts;
import vn.sunvibe.listing.core.domain.exception.ListingChangedException;
import vn.sunvibe.listing.core.domain.exception.RevisionNotSubmittableException;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RevisionPart;
import vn.sunvibe.listing.core.domain.model.listing.RevisionRule;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.RevisionViolation;
import vn.sunvibe.listing.core.domain.model.photo.DraftPhotos;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.NoLockWaits;
import vn.sunvibe.listing.core.testsupport.RecordingEventOutboxPort;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;
import vn.sunvibe.listing.core.testsupport.StubUnitProfilePort;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.LISTING;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.OTHER_SALE;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.SALE;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.SALE_VIEWER;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.UNIT;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.VERSION;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.listing;
import static vn.sunvibe.listing.core.testsupport.PhotoFixtures.standing;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.completeDraft;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.draft;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.pending;

/**
 * The photos of a Draft at its submission and in its read (listing-publish US-2 AC-4, BR-2; E06-S11 spec 3.4, 5.5,
 * S11-AC-7, S11-AC-17), with fakes: the listing row is locked before the standing, the working set and the photos are
 * read (SV-394, S13-AC-17), a live photo asks for a cover, and a received caption passes the machine check again.
 */
class ListingSubmitPhotoCaptionTest {

    private static final RevisionSubmitCommand SUBMIT = new RevisionSubmitCommand(LISTING, 1, VERSION);
    private static final String BROKEN_CAPTION = "Gọi 0905123456 hoặc www.nha-dep.vn";
    private static final RevisionViolation COVER = new RevisionViolation(RevisionPart.PHOTO_COVER, RevisionRule.REQUIRED);

    private final MovingListings listings = new MovingListings();
    private final StubAdvertisingRightPort rights = new StubAdvertisingRightPort();
    private final StubUnitProfilePort units = new StubUnitProfilePort();
    private final AtomicInteger nextId = new AtomicInteger();
    private final ListingCommandService service = new ListingCommandService(listings, rights, units,
            () -> "01ID" + nextId.incrementAndGet(), RandomGenerator.of("L64X128MixRandom"),
            new DisplayConditionsAssembler(rights, new StubUnitInventoryPort(), listings), new RecordingEventOutboxPort(),
                NoLockWaits.transaction());
    private final ListingQueryService queries = new ListingQueryService(listings, rights);

    @BeforeEach
    void completeDraftOfTheSale() {
        stored(completeDraft(1));
        rights.standing(standing(false, SALE));
        units.profile(new UnitProfileFacts(UNIT, "APARTMENT", "48", "Đà Nẵng", "20242", "Phường Hải Châu", 2, 1, 32.5));
    }

    @Test
    void submit_lockThenDraftPhotos_inOrderWithServiceNow() {
        Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);

        service.submit(SUBMIT, SALE_VIEWER);

        List<String> calls = listings.calls();
        int workingSet = calls.indexOf("findForCommand " + LISTING + " 1");
        int lock = calls.indexOf("lockRow " + LISTING);
        assertTrue(0 <= lock && lock < workingSet, calls.toString());
        String read = calls.get(workingSet + 1);
        assertTrue(read.startsWith("findDraftPhotos " + LISTING + " 1 "), calls.toString());
        assertEquals("update " + LISTING, calls.get(workingSet + 2));
        // the photos are live or not at the time the submission records, never at another one
        Instant readAt = Instant.parse(read.substring(read.lastIndexOf(' ') + 1));
        ListingHistoryEntry entry = listings.writtenHistory().getFirst();
        assertEquals(entry.occurredAt(), readAt);
        assertFalse(readAt.isBefore(before));
        assertEquals(readAt.truncatedTo(ChronoUnit.MICROS), readAt);
    }

    @Test
    void submit_lockVersionMoved_listingChanged() {
        listings.locked = Optional.of(VERSION + 1);
        assertThrows(ListingChangedException.class, () -> service.submit(SUBMIT, SALE_VIEWER));

        listings.locked = Optional.empty();
        assertThrows(ListingChangedException.class, () -> service.submit(SUBMIT, SALE_VIEWER));
        assertNothingSubmitted();
        assertTrue(listings.calls().stream().noneMatch(call -> call.startsWith("findDraftPhotos")));
    }

    /** SV-394, listing BR-16: the lead goes to another Sale while the submission waits for the listing's row. */
    @Test
    void submit_standing_askedOnceAfterTheRowLock() {
        AtomicLong atTheLock = new AtomicLong(-1);
        listings.whileWaiting = () -> {
            atTheLock.set(standingsAsked());
            rights.standing(standing(false, OTHER_SALE.userId()));
        };
        assertThrows(ListingNotFoundException.class, () -> service.submit(SUBMIT, SALE_VIEWER));
        assertEquals(0, atTheLock.get());
        assertEquals(1, standingsAsked());
        assertNothingSubmitted();

        listings.whileWaiting = () -> rights.standing(standing(false, SALE));
        assertEquals(RevisionStatus.PENDING_REVIEW, service.submit(SUBMIT, SALE_VIEWER).status());
        assertEquals(2, standingsAsked());
    }

    /** SV-394: without a row the caller still reads what the agreement of the first read says about them. */
    @Test
    void submit_rowGoneAtTheLock_scopeArchiveThenConcurrent() {
        listings.locked = Optional.empty();

        listings.whileWaiting = () -> rights.standing(standing(true, OTHER_SALE.userId()));
        assertThrows(ListingNotFoundException.class, () -> service.submit(SUBMIT, SALE_VIEWER));
        listings.whileWaiting = () -> rights.standing(standing(true, SALE));
        assertArchived();
        listings.whileWaiting = () -> rights.standing(standing(false, SALE));
        assertThrows(ListingChangedException.class, () -> service.submit(SUBMIT, SALE_VIEWER));

        assertNothingSubmitted();
    }

    /** SV-394, listing-publish US-9 AC-3: a row that moved while the submission waited is read again. */
    @Test
    void submit_archivedWhileWaiting_archivedNotConcurrent() {
        listings.locked = Optional.of(VERSION + 1);
        listings.whileWaiting = () -> listings.update(listing(LISTING, ListingState.ARCHIVED, completeDraft(1)));

        assertArchived();
        assertTrue(listings.calls().stream().noneMatch(call -> call.startsWith("findForCommand")));
    }

    @Test
    void submit_livePhoto_coverRefusalNothingSaved() {
        listings.putDraftPhotos(new DraftPhotos(1, 0, false, List.of()));

        assertEquals(List.of(COVER), refusal());
        assertNothingSubmitted();
    }

    @Test
    void submit_brokenCaption_captionEntriesAfterCover() {
        listings.putDraftPhotos(new DraftPhotos(3, 0, false, List.of("Phòng ngủ", BROKEN_CAPTION, BROKEN_CAPTION)));

        assertEquals(List.of(COVER, new RevisionViolation(RevisionPart.PHOTO_CAPTION, RevisionRule.PHONE_NUMBER),
                new RevisionViolation(RevisionPart.PHOTO_CAPTION, RevisionRule.LINK)), refusal());
        assertNothingSubmitted();
    }

    @Test
    void submit_draftPhotosNone_existingResult() {
        RevisionCommandResult result = service.submit(SUBMIT, SALE_VIEWER);

        assertEquals(new RevisionCommandResult(LISTING, 1, RevisionStatus.PENDING_REVIEW, VERSION + 1), result);
        assertEquals(List.of(ListingHistoryAction.REVISION_SUBMITTED),
                listings.writtenHistory().stream().map(ListingHistoryEntry::action).toList());
        assertEquals(List.of("profile " + UNIT), units.calls());
    }

    @Test
    void revision_draftWithPhotos_sameProblems() {
        listings.putDraftPhotos(new DraftPhotos(2, 0, false, List.of(BROKEN_CAPTION)));
        Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);

        List<RevisionViolation> problems = queries.revision(LISTING, 1, SALE_VIEWER).problems();

        assertEquals(refusal(), problems);
        assertEquals(3, problems.size());
        String read = listings.calls().stream().filter(call -> call.startsWith("findDraftPhotos")).findFirst()
                .orElseThrow();
        assertFalse(Instant.parse(read.substring(read.lastIndexOf(' ') + 1)).isBefore(before));
    }

    @Test
    void revision_draftIncompleteWithPhoto_textProblemsFirst() {
        InMemoryListingRepository incomplete = new InMemoryListingRepository();
        incomplete.put(listing(LISTING, ListingState.UNPUBLISHED, draft(1)));
        List<RevisionViolation> withoutPhotos = new ListingQueryService(incomplete, rights)
                .revision(LISTING, 1, SALE_VIEWER).problems();
        incomplete.putDraftPhotos(new DraftPhotos(1, 0, false, List.of()));

        List<RevisionViolation> problems = new ListingQueryService(incomplete, rights)
                .revision(LISTING, 1, SALE_VIEWER).problems();

        assertEquals(withoutPhotos, problems.subList(0, withoutPhotos.size()));
        assertEquals(List.of(COVER), problems.subList(withoutPhotos.size(), problems.size()));
    }

    @Test
    void revision_submittedWithPhotos_noProblemsNoPhotoRead() {
        InMemoryListingRepository submitted = new InMemoryListingRepository();
        submitted.put(listing(LISTING, ListingState.UNPUBLISHED, pending(1)));
        submitted.putDraftPhotos(new DraftPhotos(1, 0, false, List.of()));

        assertEquals(List.of(), new ListingQueryService(submitted, rights).revision(LISTING, 1, SALE_VIEWER).problems());
        assertTrue(submitted.calls().stream().noneMatch(call -> call.startsWith("findDraftPhotos")));
    }

    private void stored(ListingRevision revision) {
        listings.put(listing(LISTING, ListingState.UNPUBLISHED, revision));
    }

    private List<RevisionViolation> refusal() {
        return assertThrows(RevisionNotSubmittableException.class, () -> service.submit(SUBMIT, SALE_VIEWER))
                .violations();
    }

    private void assertArchived() {
        assertEquals(ListingRefusedException.Reason.LISTING_ARCHIVED, assertThrows(ListingRefusedException.class,
                () -> service.submit(SUBMIT, SALE_VIEWER)).reason());
    }

    private long standingsAsked() {
        return rights.calls().stream().filter(call -> call.startsWith("standings")).count();
    }

    private void assertNothingSubmitted() {
        assertEquals(RevisionStatus.DRAFT, listings.stored(LISTING).orElseThrow().revisions().getFirst().status());
        assertTrue(listings.calls().stream().noneMatch(call -> call.startsWith("update")));
        assertEquals(List.of(), listings.writtenHistory());
        assertEquals(List.of(), units.calls());
    }

    /**
     * The row version a concurrent command left behind the lock, the stored one by default, and what others commit while
     * the submission waits for it.
     */
    private static final class MovingListings extends InMemoryListingRepository {

        private Optional<Long> locked = Optional.of(VERSION);
        private Runnable whileWaiting = () -> { };

        @Override
        protected Optional<Long> lockedVersion(String listingId) {
            whileWaiting.run();
            return locked;
        }
    }
}
