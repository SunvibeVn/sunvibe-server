package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.ListingPublicListView;
import vn.sunvibe.listing.core.application.query.ListingPublicView;
import vn.sunvibe.listing.core.application.shared.external.property.WardFacts;
import vn.sunvibe.listing.core.application.usecase.ListingPageFacts;
import vn.sunvibe.listing.core.application.usecase.ListingPublicListQuery;
import vn.sunvibe.listing.core.application.usecase.ListingPublicQueryUseCase;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.domain.model.listing.UnitSnapshot;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubWardCatalogPort;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CODE;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.NOW;

/**
 * What the page signal asks of listing (listing-detail E07-S4 spec E07S4-D3): the code of a listing, and whether its page
 * may be shown now by the public read's own answer; for a hidden listing that was live, the URL words of its live
 * revision; what the public read cannot read is passed on, never taken for hidden.
 */
class ListingPageSignalServiceTest {

    private static final String LISTING = "01JFQ9P0000000000000000001";

    private final InMemoryListingRepository listings = new InMemoryListingRepository();
    private final StubWardCatalogPort wards = new StubWardCatalogPort()
            .ward(new WardFacts("20194", "Hải Vân", "WARD", "48", "Đà Nẵng"));
    private final PublicRead publicRead = new PublicRead();

    private final ListingPageSignalService service = new ListingPageSignalService(listings, publicRead, wards);

    @Test
    void pageCode_knownListing_itsCode() {
        stored(live(1, RevisionFixtures.unitSnapshot()));

        assertEquals(Optional.of(CODE.value()), service.pageCode(LISTING));
    }

    @Test
    void pageCode_unknownId_empty() {
        assertEquals(Optional.empty(), service.pageCode(LISTING));
    }

    /** The public read answers the listing of the code: shown, and no address is needed. */
    @Test
    void pageFacts_shown_shownNow() {
        stored(live(1, RevisionFixtures.unitSnapshot()));

        ListingPageFacts facts = service.pageFacts(LISTING);

        assertAll(
                () -> assertEquals(ListingPageFacts.shownNow(), facts),
                () -> assertEquals(List.of(CODE.value()), publicRead.codes),
                () -> assertEquals(List.of(), wards.calls()));
    }

    /**
     * Hidden: the words of the live revision's unit and the catalog's ward, as the public answer builds them, whatever a
     * later revision holds.
     */
    @Test
    void pageFacts_hiddenOnceLive_wordsOfTheLiveRevision() {
        stored(live(1, RevisionFixtures.unitSnapshot()), ListingRevision.load("R2", 2, RevisionStatus.PENDING_REVIEW, "S1",
                CREATED, CREATED, RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(),
                new UnitSnapshot("HOUSE", null, null, null, null, 4, 2, 90), CREATED, "S1"));
        publicRead.failure = new ListingNotFoundException();

        ListingPageFacts facts = service.pageFacts(LISTING);

        assertEquals(List.of("false", "true", "can-ho-chung-cu-2-phong-ngu-phuong-hai-van"), List.of(
                String.valueOf(facts.shown()), String.valueOf(facts.hiddenOnceLive()), facts.hiddenUrlWordsOrNull()));
    }

    /** E07S4-D3: a ward the catalog does not hold leaves its words out; a revision without a place reads no ward. */
    @Test
    void pageFacts_wardOutsideTheCatalog_wordsWithoutWard() {
        stored(live(1, new UnitSnapshot("APARTMENT", "48", "Đà Nẵng", "99999", "Phường Cũ", 2, 1, 32.5)));
        publicRead.failure = new ListingNotFoundException();

        assertEquals(ListingPageFacts.hiddenOnceLive("can-ho-chung-cu-2-phong-ngu"), service.pageFacts(LISTING));
        assertEquals(List.of("ward 99999"), wards.calls());
    }

    /** A listing hidden because no revision of it ever went live has no page to check. */
    @Test
    void pageFacts_neverLive_neverLive() {
        stored(RevisionFixtures.pending(1));
        publicRead.failure = new ListingNotFoundException();

        assertEquals(ListingPageFacts.neverLive(), service.pageFacts(LISTING));
    }

    @Test
    void pageFacts_unknownId_neverLive() {
        assertEquals(ListingPageFacts.neverLive(), service.pageFacts(LISTING));
        assertEquals(List.of(), publicRead.codes);
    }

    /** Fail closed: a fact listing cannot read is no answer; the same exception leaves the read. */
    @Test
    void pageFacts_unreadable_passedOn() {
        stored(live(1, RevisionFixtures.unitSnapshot()));
        for (RuntimeException failure : List.of(new IllegalStateException("unreadable"),
                new IllegalArgumentException("unreadable"))) {
            publicRead.failure = failure;

            assertSame(failure, assertThrows(RuntimeException.class, () -> service.pageFacts(LISTING)));
        }
    }

    /** The three answers are apart: words, empty ones included, belong to a hidden listing that was live only. */
    @Test
    void pageFacts_shownWithWords_refused() {
        assertThrows(IllegalArgumentException.class, () -> new ListingPageFacts(true, "nha"));
        assertThrows(IllegalArgumentException.class, () -> ListingPageFacts.hiddenOnceLive(null));
        assertEquals(List.of(false, true, false), List.of(ListingPageFacts.shownNow().hiddenOnceLive(),
                ListingPageFacts.hiddenOnceLive("").hiddenOnceLive(), ListingPageFacts.neverLive().hiddenOnceLive()));
    }

    private void stored(ListingRevision... revisions) {
        listings.put(Listing.load(LISTING, CODE, "01UNIT00000000000000000001", TransactionType.LONG_TERM_RENT,
                "01AGREEMENT000000000000001", ListingState.PUBLISHED, "S1", CREATED, CREATED, 7L, List.of(revisions)));
    }

    private static ListingRevision live(int revisionNo, UnitSnapshot unit) {
        return ListingRevision.load("R" + revisionNo, revisionNo, RevisionStatus.LIVE, "S1", CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), unit, CREATED, "S1", null, NOW, null);
    }

    /** The public read: any listing shown, unless a failure is set; the codes asked are recorded. */
    private static final class PublicRead implements ListingPublicQueryUseCase {

        private final List<String> codes = new ArrayList<>();
        private RuntimeException failure;

        @Override
        public ListingPublicView publicListing(String code) {
            codes.add(code);
            if (failure != null) {
                throw failure;
            }
            return null;
        }

        @Override
        public ListingPublicListView publicListings(ListingPublicListQuery query) {
            throw new UnsupportedOperationException("the page signal reads no list");
        }
    }
}
