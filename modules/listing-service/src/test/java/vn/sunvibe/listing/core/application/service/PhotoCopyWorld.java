package vn.sunvibe.listing.core.application.service;

import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingAnswerFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementTermsFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitAgreementPair;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingPublication;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository.Source;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoCopyRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingPhotoRepository;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.ReadyPhotos;
import vn.sunvibe.listing.core.testsupport.RecordingEventOutboxPort;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;
import vn.sunvibe.shared.outbox.OutboxEvent;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CODE;

/**
 * One listing that is shown at {@link #NOW} with its live, approved revision 1, over the in-memory doubles that a step of
 * its public photo copies uses (listing-publish E06-S14 spec 5.3 to 5.7). {@link #calls} holds what the steps lock, read
 * and write across the doubles, in order.
 */
final class PhotoCopyWorld {

    static final String LISTING = "01JFQ9P0000000000000000001";
    static final String UNIT = "01UNIT00000000000000000001";
    static final String AGREEMENT = "01AGREEMENT000000000000001";
    static final Instant NOW = Instant.parse("2026-12-01T03:00:00Z");
    static final PhotoPublicationSettings ON = new PhotoPublicationSettings(true, true);
    /** Turned off, with the store from which the copies can still be removed. */
    static final PhotoPublicationSettings SWITCHED_OFF = new PhotoPublicationSettings(false, true);

    final List<String> calls = new ArrayList<>();
    /** What happens while a command waits for the listing's row and for E05's agreement. */
    Runnable whileRowLocks = () -> {
    };
    Runnable whileAgreementLocks = () -> {
    };
    final StubUnitInventoryPort units = new StubUnitInventoryPort();
    final StubAdvertisingRightPort rights = new StubAdvertisingRightPort() {
        @Override
        public List<AdvertisingReviewFacts> reviews(Collection<UnitAgreementPair> pairs, Instant now) {
            calls.add("reviews");
            return super.reviews(pairs, now);
        }

        @Override
        public Optional<AdvertisingAnswerFacts> answerUnderShareLock(String unitId, String agreementId, Instant now) {
            calls.add("answerUnderShareLock");
            whileAgreementLocks.run();
            return super.answerUnderShareLock(unitId, agreementId, now);
        }

        @Override
        public Optional<AdvertisingReviewFacts> review(String unitId, String agreementId, Instant now) {
            calls.add("review");
            return super.review(unitId, agreementId, now);
        }
    };
    final InMemoryListingRepository listings = new InMemoryListingRepository() {
        @Override
        public Optional<Long> lockRow(String listingId) {
            calls.add("lockRow");
            whileRowLocks.run();
            return super.lockRow(listingId);
        }

        @Override
        public Optional<ListingPublication> findPublication(String code) {
            return published ? super.findPublication(code) : Optional.empty();
        }
    };
    final InMemoryListingPhotoRepository photos = new InMemoryListingPhotoRepository() {
        @Override
        public List<ReadyPhoto> findReadyPhotos(String listingId, int revisionNo) {
            calls.add("findReadyPhotos");
            return super.findReadyPhotos(listingId, revisionNo);
        }
    };
    /** The rows of a photo's files where a test gives others than those of {@link ReadyPhotos}. */
    final Map<String, List<Source>> sources = new HashMap<>();
    final InMemoryListingPhotoCopyRepository copies = new InMemoryListingPhotoCopyRepository(photos, calls) {
        @Override
        public List<Source> findSources(String photoId) {
            return sources.containsKey(photoId) ? sources.get(photoId) : super.findSources(photoId);
        }
    };
    final RecordingEventOutboxPort outbox = new RecordingEventOutboxPort() {
        @Override
        public void append(OutboxEvent event) {
            calls.add("append " + event.type());
            super.append(event);
        }
    };
    final ReadyPhotos ready = new ReadyPhotos(LISTING, photos, copies);
    private boolean published = true;
    private int drawn;

    PhotoCopyWorld() {
        state(ListingState.PUBLISHED);
        permission(true, true);
        units.availability(new UnitAvailabilityFacts(UNIT, "P101", "AVAILABLE", false));
        confirmedBefore(NOW, 3);
        copies.approvedLive(LISTING, 1);
    }

    /** The latest valid confirmation is so many days old at the instant. */
    void confirmedBefore(Instant at, int days) {
        listings.putFreshness(LISTING, new FreshnessSummary(FreshnessPolicy.today(at).minusDays(days), true), null);
    }

    /** The steps with names that a test can tell: {@link #drawn(int)} counted from 1. */
    PhotoCopySteps steps(PhotoPublicationSettings settings) {
        return new PhotoCopySteps(listings, photos, copies, conditions(), rights, settings, outbox,
                () -> drawn(++drawn));
    }

    DisplayConditionsAssembler conditions() {
        return new DisplayConditionsAssembler(rights, units, listings);
    }

    static String drawn(int number) {
        return String.format("a%031x", number);
    }

    /** The listing stored in the state, with its live revision and the public data of that revision. */
    void state(ListingState state) {
        Listing listing = listing(LISTING, state);
        listings.replace(listing);
        listings.putPublication(ListingPublication.of(listing, listing.revisions().getFirst()).orElseThrow());
    }

    /** A listing in the state, with a live revision. */
    static Listing listing(String listingId, ListingState state) {
        ListingRevision live = ListingRevision.load("R1", 1, RevisionStatus.LIVE, "S1", RevisionFixtures.CREATED,
                RevisionFixtures.CREATED, RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(),
                RevisionFixtures.unitSnapshot(), RevisionFixtures.CREATED, "S1", null, RevisionFixtures.NOW, null, true);
        return Listing.load(listingId, CODE, UNIT, TransactionType.LONG_TERM_RENT, AGREEMENT, state, "S1",
                RevisionFixtures.CREATED, RevisionFixtures.CREATED, 7L, List.of(live));
    }

    void withoutPublication() {
        published = false;
        copies.deletePublication(LISTING);
    }

    /** E05 allows the advertising, and the two photo items as given, in each of its answers. */
    void permission(boolean interior, boolean exterior) {
        e05(true, List.of(), interior, exterior);
    }

    void e05(boolean allowed, List<String> groups, boolean interior, boolean exterior) {
        AgreementTermsFacts.Terms terms = DisplayConditionsAssemblerTest.snapshotTerms();
        rights.review(new AdvertisingReviewFacts(UNIT, AGREEMENT, false, allowed, groups, null, interior, exterior, terms,
                null, null));
        rights.answer(new AdvertisingAnswerFacts(UNIT, AGREEMENT, false, allowed, groups));
        rights.terms(UNIT, AGREEMENT, new AgreementTermsFacts(false, terms, null, null));
    }

    /** An attempt of the photo that a worker holds until the time given. */
    PhotoCopy copying(int number, int attemptNo, Instant leaseUntil) {
        PhotoCopy copy = new PhotoCopy(ReadyPhotos.imageId(number), ReadyPhotos.photoId(number), LISTING,
                PhotoCopyState.COPYING, attemptNo, NOW.minusSeconds(60), "lease-" + number, leaseUntil, null, null, null, 0);
        copies.put(copy, null);
        return copy;
    }

    PhotoCopy copy(String imageId) {
        return copies.stored(imageId).copy();
    }

    /** The photos and states of all copies on record, in the order they were recorded. */
    List<String> recorded() {
        return copies.stored().stream().map(row -> row.copy().photoId() + " " + row.copy().state()).toList();
    }

    /** What {@link #recorded()} answers for the photo in the state. */
    static String row(int number, PhotoCopyState state) {
        return ReadyPhotos.photoId(number) + " " + state;
    }
}
