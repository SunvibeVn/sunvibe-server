package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingPublication;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.PublicFingerprint;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.RecordingAgreementEndUseCase;
import vn.sunvibe.listing.core.testsupport.RecordingEventOutboxPort;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.shared.outbox.ListingChangedEvent;
import vn.sunvibe.shared.outbox.OutboxEvent;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Listing's answer to E05's event (listing-publish E06-S7 spec E06S7-D13; criterion PB-16, Review Focus 5): every
 * listing of the unit that has a publication row is signalled, one listing event each, in id order; a unit without
 * one is signalled nothing. The fake holds a published listing of another unit in every case, so a read that ignores
 * the unit signals it. Pinned before listing-publish E06-S7c (spec section 8.1), which keeps these two tests as they
 * are and adds {@code signalUnit_publishedListings_fingerprintsCleared} (E06S7c-D6, LJ-9). Pinned before listing-publish
 * E06-S9 (spec section 8.1), which keeps these tests as they are but for the edits its section 8.3 lists.
 */
class ListingSignalServiceTest {

    private static final String UNIT = "01J000000000000000000000N1";
    private static final String OTHER_UNIT = "01J000000000000000000000N2";
    private static final String FIRST = "01J0000000000000000000000A";
    private static final String SECOND = "01J0000000000000000000000C";
    private static final String OF_OTHER_UNIT = "01J0000000000000000000000B";
    private static final Instant CREATED = Instant.parse("2026-11-20T03:00:00Z");
    private static final Instant LIVE_AT = Instant.parse("2026-11-27T03:00:00Z");

    private final InMemoryListingRepository listings = new InMemoryListingRepository();
    private final RecordingEventOutboxPort outbox = new RecordingEventOutboxPort();
    private final ListingSignalService service = new ListingSignalService(listings, new RecordingAgreementEndUseCase(),
            outbox);

    /** Review Focus 5: two published listings of the unit, both signalled, in id order. */
    @Test
    void signalUnit_twoPublishedListings_bothSignalledInIdOrder() {
        published(SECOND, UNIT, "TD-2345-678C");
        published(OF_OTHER_UNIT, OTHER_UNIT, "TD-2345-678B");
        published(FIRST, UNIT, "TD-2345-678A");

        service.signalUnit(UNIT);

        assertEquals(List.of(ListingChangedEvent.now(FIRST), ListingChangedEvent.now(SECOND)), outbox.events());
    }

    /** PB-16: a unit without a published listing: nothing is appended. */
    @Test
    void signalUnit_unitWithoutPublished_none() {
        published(OF_OTHER_UNIT, OTHER_UNIT, "TD-2345-678B");

        service.signalUnit(UNIT);

        assertEquals(List.of(), outbox.events());
    }

    /**
     * listing-publish E06-S7c spec E06S7c-D6, LJ-9 (fake half): the unit's listings lose their stored fingerprints, in the
     * consumer's one transaction and before its appends, so the next run of the listing job signals each once more; the
     * fingerprint of a listing of another unit stays.
     */
    @Test
    void signalUnit_publishedListings_fingerprintsCleared() {
        List<String> shared = new ArrayList<>();
        InMemoryListingRepository repository = new InMemoryListingRepository() {
            @Override
            public void deleteFingerprints(Collection<String> listingIds) {
                shared.add("delete");
                super.deleteFingerprints(listingIds);
            }
        };
        RecordingEventOutboxPort appends = new RecordingEventOutboxPort() {
            @Override
            public void append(OutboxEvent event) {
                shared.add("append");
                super.append(event);
            }
        };
        PublicFingerprint visible = new PublicFingerprint(true, 3);
        for (String[] listing : List.of(new String[] {SECOND, UNIT, "TD-2345-678C"},
                new String[] {OF_OTHER_UNIT, OTHER_UNIT, "TD-2345-678B"}, new String[] {FIRST, UNIT, "TD-2345-678A"})) {
            publishedIn(repository, listing[0], listing[1], listing[2]);
            repository.putFingerprint(listing[0], visible);
        }

        new ListingSignalService(repository, new RecordingAgreementEndUseCase(), appends).signalUnit(UNIT);

        assertAll(
                () -> assertEquals(List.of("findPublishedListingIds " + UNIT, "deleteFingerprints " + List.of(FIRST,
                        SECOND)), repository.calls()),
                () -> assertEquals(Map.of(OF_OTHER_UNIT, visible), repository.fingerprints(),
                        "the unit's fingerprints gone, the other unit's kept"),
                () -> assertEquals(List.of(ListingChangedEvent.now(FIRST), ListingChangedEvent.now(SECOND)),
                        appends.events()),
                () -> assertEquals(List.of("delete", "append", "append"), shared, "the delete before the appends"));
    }

    /**
     * listing-publish E06-S9 spec E06S9-D8: the consumer first archives the unit's listings whose agreement ended, then
     * reads, clears and signals as before; the repository sees the same calls.
     */
    @Test
    void signalUnit_unit_archiveEndedOfUnitFirst() {
        List<String> shared = new ArrayList<>();
        RecordingAgreementEndUseCase agreementEnds = new RecordingAgreementEndUseCase() {
            @Override
            public int archiveEndedOfUnit(String unitId, Instant now) {
                shared.add("archiveEndedOfUnit");
                return super.archiveEndedOfUnit(unitId, now);
            }
        };
        InMemoryListingRepository repository = new InMemoryListingRepository() {
            @Override
            public List<String> findPublishedListingIds(String unitId) {
                shared.add("findPublishedListingIds");
                return super.findPublishedListingIds(unitId);
            }
        };
        publishedIn(repository, FIRST, UNIT, "TD-2345-678A");

        new ListingSignalService(repository, agreementEnds, outbox).signalUnit(UNIT);

        assertAll(
                () -> assertEquals(List.of("archiveEndedOfUnit " + UNIT), agreementEnds.calls()),
                () -> assertEquals(List.of("archiveEndedOfUnit", "findPublishedListingIds"), shared),
                () -> assertEquals(List.of("findPublishedListingIds " + UNIT, "deleteFingerprints " + List.of(FIRST)),
                        repository.calls()),
                () -> assertEquals(List.of(ListingChangedEvent.now(FIRST)), outbox.events()));
    }

    /** A listing of the unit, stored Published with its live revision 1 and its publication row. */
    private void published(String listingId, String unitId, String code) {
        ListingRevision live = ListingRevision.load("R" + listingId, 1, RevisionStatus.LIVE, "S1", CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), RevisionFixtures.unitSnapshot(),
                CREATED, "S1", null, LIVE_AT, null, true);
        Listing listing = Listing.load(listingId, ListingCode.of(code), unitId, TransactionType.LONG_TERM_RENT,
                "AGREEMENT-" + listingId, ListingState.PUBLISHED, "S1", CREATED, CREATED, 3L, List.of(live));
        listings.put(listing);
        listings.putPublication(ListingPublication.of(listing, live).orElseThrow());
    }

    /** As {@link #published(String, String, String)}, in the repository given. */
    private static void publishedIn(InMemoryListingRepository repository, String listingId, String unitId,
                                    String code) {
        ListingRevision live = ListingRevision.load("R" + listingId, 1, RevisionStatus.LIVE, "S1", CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), RevisionFixtures.unitSnapshot(),
                CREATED, "S1", null, LIVE_AT, null, true);
        Listing listing = Listing.load(listingId, ListingCode.of(code), unitId, TransactionType.LONG_TERM_RENT,
                "AGREEMENT-" + listingId, ListingState.PUBLISHED, "S1", CREATED, CREATED, 3L, List.of(live));
        repository.put(listing);
        repository.putPublication(ListingPublication.of(listing, live).orElseThrow());
    }
}
