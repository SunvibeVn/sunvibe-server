package vn.sunvibe.listing.core.application.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementTermsFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitAgreementPair;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitInventoryPort;
import vn.sunvibe.listing.core.application.shared.external.property.WardFacts;
import vn.sunvibe.listing.core.application.shared.external.survey.VisitDatePort;
import vn.sunvibe.listing.core.application.usecase.EndedListingsPage;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingPublication;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.PublicFingerprint;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.domain.repository.PublicationCandidate;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.NoDatabaseTransactions;
import vn.sunvibe.listing.core.testsupport.RecordingAgreementEndUseCase;
import vn.sunvibe.listing.core.testsupport.RecordingEventOutboxPort;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;
import vn.sunvibe.listing.core.testsupport.StubVisitDatePort;
import vn.sunvibe.listing.core.testsupport.StubWardCatalogPort;
import vn.sunvibe.shared.outbox.ListingChangedEvent;
import vn.sunvibe.shared.outbox.OutboxEvent;
import vn.sunvibe.shared.time.AppClock;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;

/**
 * The listing job's run (listing-publish E06-S7c spec E06S7c-D2 to D5, D10; criteria LJ-6 fake half, LJ-13 to LJ-17,
 * LJ-23, LJ-24; plan E06S7c-P3 to P6, Review Focus 1 to 3) over the in-memory fakes and a transaction manager with no
 * database: one lease claimed, the listings with a publication row walked in id-ordered chunks, each listing's verdict
 * decided as the public read decides it, a signal appended with each changed fingerprint, a failed chunk counted and
 * skipped, the lease released, and log lines of fixed codes with counts only. Pinned before listing-publish E06-S9 (spec
 * section 8.1), which keeps these tests as they are but for the edits its section 8.3 lists.
 */
class ListingEvaluationServiceTest {

    private static final String RUN = "LISTING_EVALUATION_RUN";
    private static final String FAILED = "LISTING_EVALUATION_CHUNK_FAILED";
    private static final String ARCHIVE_RUN = "LISTING_ARCHIVE_RUN";
    private static final PhotoPublicationSettings PUBLICATION_ON = new PhotoPublicationSettings(true, true);

    private final InMemoryListingRepository listings = new InMemoryListingRepository();
    private final StubAdvertisingRightPort rights = new StubAdvertisingRightPort();
    private final StubUnitInventoryPort units = new StubUnitInventoryPort();
    private final RecordingEventOutboxPort outbox = new RecordingEventOutboxPort();
    private final Instant now = AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
    private final Logger logger = (Logger) LoggerFactory.getLogger(ListingEvaluationService.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    void attachLogs() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void detachLogs() {
        logger.detachAppender(logs);
    }

    /**
     * LJ-13, E06S7c-P3: five listings in chunks of two: pages after no cursor, the 2nd id and the 4th id; three chunks,
     * every listing signalled once and stored visible; no set read above the chunk; the transactions are the claim, a
     * read-only one per page and a READ COMMITTED one per chunk, and the release.
     */
    @Test
    void runOnceAt_fiveListingsChunkOfTwo_threeChunks() {
        List<String> ids = firstSight(5);
        List<Integer> pageSizes = new ArrayList<>();
        InMemoryListingRepository repository = pageSizesInto(pageSizes);
        moveWorldTo(repository, ids);
        List<Integer> reviewSizes = new ArrayList<>();
        List<Integer> unitSizes = new ArrayList<>();
        StubAdvertisingRightPort sizedRights = sizedRights(reviewSizes);
        StubUnitInventoryPort sizedUnits = sizedUnits(unitSizes);
        copyFacts(ids, sizedRights, sizedUnits);
        List<String> transactions = new ArrayList<>();

        service(repository, sizedRights, sizedUnits, recording(transactions), outbox, 2).runOnceAt(now);

        Map<String, PublicFingerprint> visible = new HashMap<>();
        ids.forEach(id -> visible.put(id, new PublicFingerprint(true, 7)));
        assertAll(
                () -> assertEquals(List.of("findPublishedListingIdsAfter null 2",
                        "findPublishedListingIdsAfter " + ids.get(1) + " 2",
                        "findPublishedListingIdsAfter " + ids.get(3) + " 2"), pageCalls(repository)),
                () -> assertEquals(List.of(2, 2, 1), pageSizes, "the pages' answers"),
                () -> assertEquals(3, callsNamed(repository, "findPublicationCandidates").size()),
                () -> assertEquals(ids.stream().map(ListingChangedEvent::now).toList(), outbox.events()),
                () -> assertEquals(visible, repository.fingerprints()),
                () -> assertEquals(List.of(), reviewSizes.stream().filter(size -> size > 2).toList(),
                        "every reviews call holds at most 2 pairs"),
                () -> assertEquals(List.of(), unitSizes.stream().filter(size -> size > 2).toList(),
                        "every availability call holds at most 2 units"),
                () -> assertEquals(List.of(READ_WRITE, READ_ONLY, READ_WRITE, READ_ONLY, READ_WRITE, READ_ONLY,
                        READ_WRITE, READ_WRITE), transactions));
    }

    /** LJ-13: four listings in chunks of two: the third page is empty and has no chunk. */
    @Test
    void runOnceAt_fourListingsChunkOfTwo_twoChunksThreePages() {
        List<String> ids = firstSight(4);
        List<Integer> pageSizes = new ArrayList<>();
        InMemoryListingRepository repository = pageSizesInto(pageSizes);
        moveWorldTo(repository, ids);

        service(repository, rights, units, new NoDatabaseTransactions(), outbox, 2).runOnceAt(now);

        assertAll(
                () -> assertEquals(List.of(2, 2, 0), pageSizes, "three pages"),
                () -> assertEquals(2, callsNamed(repository, "findPublicationCandidates").size(), "two chunks"));
    }

    /**
     * LJ-6, fake half (E06S7c-D3): for each condition, in a world of its own with one listing never evaluated, the
     * stored verdict equals "the public query answers the listing".
     */
    @Test
    void runOnceAt_eachCondition_verdictEqualsPublicQuery() {
        Map<String, Consumer<World>> conditions = new LinkedHashMap<>();
        conditions.put("suspension", world -> world.review(false, false, List.of("SUSPENDED"), terms()));
        conditions.put("agreement ended", world -> world.review(true, false, List.of("ENDED"), terms()));
        conditions.put("unit occupied", world -> world.unit("OCCUPIED", false));
        conditions.put("confirmation 20 days back", world -> world.freshness(
                new FreshnessSummary(world.today().minusDays(20), true)));
        conditions.put("latest record not valid", world -> world.freshness(
                new FreshnessSummary(world.today().minusDays(3), false)));
        conditions.put("owner group", world -> world.review(false, false, List.of("OWNER"), terms()));
        conditions.put("basis group", world -> world.review(false, false, List.of("BASIS"), terms()));
        conditions.put("stored paused", world -> world.state(ListingState.PAUSED));
        conditions.put("other terms in effect", world -> world.review(false, true, List.of(), otherTerms()));
        conditions.put("availability differs", world -> world.unit("AVAILABLE", true));
        conditions.put("unit unknown to property", World::noUnit);
        conditions.put("no E05 answer", World::noReview);
        conditions.put("visible", world -> { });

        List<String> stored = new ArrayList<>();
        List<String> publicAnswers = new ArrayList<>();
        conditions.forEach((name, condition) -> {
            World world = new World();
            condition.accept(world);
            world.build();
            Instant at = AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
            world.service().runOnceAt(at);
            PublicFingerprint fingerprint = world.listings.fingerprints().get(World.LISTING);
            stored.add(name + " " + (fingerprint == null ? null : fingerprint.visible()));
            publicAnswers.add(name + " " + world.publicAnswersData());
        });

        assertEquals(publicAnswers, stored);
    }

    /** LJ-14: an unknown E05 group hides that listing only; the others are evaluated; counts in the RUN line. */
    @Test
    void runOnceAt_unknownGroup_thatListingHiddenOthersEvaluated() {
        List<String> ids = storedVisible(3);
        rights.review(reviewOf(1, false, false, List.of("SOMETHING_NEW"), terms()));

        service(250).runOnceAt(now);

        assertAll(
                () -> assertEquals(List.of(ListingChangedEvent.now(ids.get(1))), outbox.events()),
                () -> assertEquals(new PublicFingerprint(false, 7), listings.fingerprints().get(ids.get(1))),
                () -> assertEquals(List.of("INFO " + RUN + " listings=3 changed=1 unreadable=1 failedChunks=0 millis=*"),
                        lines()));
    }

    /** LJ-15: the second chunk fails: the first and the third are written and signalled, the lease released. */
    @Test
    void runOnceAt_secondChunkFails_othersWrittenLeaseReleased() {
        List<String> ids = firstSight(6);
        StubUnitInventoryPort failingSecond = failingOnCall(2, "the unit read failed");
        copyFacts(ids, rights, failingSecond);

        service(listings, rights, failingSecond, new NoDatabaseTransactions(), outbox, 2).runOnceAt(now);

        List<String> written = List.of(ids.get(0), ids.get(1), ids.get(4), ids.get(5));
        assertAll(
                () -> assertEquals(written.stream().map(ListingChangedEvent::now).toList(), outbox.events()),
                () -> assertEquals(Set.copyOf(written), listings.fingerprints().keySet()),
                () -> assertEquals(now, listings.leaseUntil(), "the lease released"),
                () -> assertEquals(List.of("WARN " + FAILED + " listings=2 error=RuntimeException"), warnLines()));
    }

    /**
     * listing-detail E07-S3 spec E07S3-D8: the visit date read of the second chunk fails: that chunk fails as a failed set
     * read does (counted, its WARN line), the first and the third are written and signalled, the lease released.
     */
    @Test
    void runOnceAt_visitDateReadFails_chunkFailedOthersWritten() {
        List<String> ids = firstSight(6);
        for (int n = 1; n <= 6; n++) {
            units.availability(new UnitAvailabilityFacts(unitOf(n), "P10" + n, "AVAILABLE", false, List.of("RV" + n)));
        }
        int[] calls = {0};
        VisitDatePort failingSecond = revisionIds -> {
            if (++calls[0] == 2) {
                throw new RuntimeException("the visit date read failed");
            }
            return Map.of();
        };

        service(listings, rights, units, failingSecond, new NoDatabaseTransactions(), outbox, 2).runOnceAt(now);

        List<String> written = List.of(ids.get(0), ids.get(1), ids.get(4), ids.get(5));
        assertAll(
                () -> assertEquals(written.stream().map(ListingChangedEvent::now).toList(), outbox.events()),
                () -> assertEquals(Set.copyOf(written), listings.fingerprints().keySet()),
                () -> assertEquals(now, listings.leaseUntil(), "the lease released"),
                () -> assertEquals(List.of("WARN " + FAILED + " listings=2 error=RuntimeException"), warnLines()));
    }

    /**
     * E07S3-D10: a visible listing stored with date A whose usable source now answers date B: one guarded save of the
     * fingerprint with B over the one read, and one signal; the next run, B stored, neither.
     */
    @Test
    void evaluate_dateChanged_signalsOnce() {
        String listing = firstSight(1).getFirst();
        LocalDate dateA = LocalDate.of(2026, 11, 20);
        LocalDate dateB = LocalDate.of(2026, 11, 25);
        listings.putFingerprint(listing, new PublicFingerprint(true, 7, dateA));
        units.availability(new UnitAvailabilityFacts(unitOf(1), "P101", "AVAILABLE", false, List.of("RV1")));
        ListingEvaluationService service = service(listings, rights, units,
                new StubVisitDatePort().withDate("RV1", dateB), new NoDatabaseTransactions(), outbox, 250);

        service.runOnceAt(now);
        List<String> savesOfFirst = callsNamed(listings, "saveFingerprint");
        List<OutboxEvent> eventsOfFirst = outbox.events();
        service.runOnceAt(now);

        assertAll(
                () -> assertEquals(List.of("saveFingerprint " + listing + " " + new PublicFingerprint(true, 7, dateA) + " "
                        + new PublicFingerprint(true, 7, dateB)), savesOfFirst),
                () -> assertEquals(List.of(ListingChangedEvent.now(listing)), eventsOfFirst),
                () -> assertEquals(new PublicFingerprint(true, 7, dateB), listings.fingerprints().get(listing)),
                () -> assertEquals(savesOfFirst, callsNamed(listings, "saveFingerprint"), "the second run saves none"),
                () -> assertEquals(eventsOfFirst, outbox.events(), "the second run signals none"));
    }

    /**
     * E07S3-D10: a hidden listing whose unit has usable sources: survey is not asked, and its fingerprint holds no date.
     */
    @Test
    void evaluate_hiddenListing_noDateNoRead() {
        String listing = firstSight(1).getFirst();
        units.availability(new UnitAvailabilityFacts(unitOf(1), "P101", "OCCUPIED", false, List.of("RV1")));
        StubVisitDatePort visitDates = new StubVisitDatePort().withDate("RV1", LocalDate.of(2026, 11, 25));

        service(listings, rights, units, visitDates, new NoDatabaseTransactions(), outbox, 250).runOnceAt(now);

        assertAll(
                () -> assertEquals(List.of(), visitDates.calls()),
                () -> assertEquals(new PublicFingerprint(false, 7, null), listings.fingerprints().get(listing)));
    }

    /**
     * listing-detail E07-S4 spec E07S4-D7: two listings last seen hidden and shown now: per listing in id order, the
     * publication row marked with the run's time before the fingerprint is written, the order the archive takes them in.
     */
    @Test
    void evaluate_hiddenToShown_marksBeforeTheFingerprint() {
        List<String> ids = firstSight(2);
        PublicFingerprint hidden = new PublicFingerprint(false, 7);
        PublicFingerprint shown = new PublicFingerprint(true, 7);
        ids.forEach(id -> listings.putFingerprint(id, hidden));

        service(250).runOnceAt(now);

        assertAll(
                () -> assertEquals(List.of("markPublicChanged " + ids.get(0),
                        "saveFingerprint " + ids.get(0) + " " + hidden + " " + shown, "markPublicChanged " + ids.get(1),
                        "saveFingerprint " + ids.get(1) + " " + hidden + " " + shown), listings.calls().stream()
                        .filter(call -> call.startsWith("markPublicChanged ") || call.startsWith("saveFingerprint "))
                        .toList()),
                () -> assertEquals(List.of(now, now), listings.markedTimes()),
                () -> assertEquals(ids.stream().map(ListingChangedEvent::now).toList(), outbox.events()));
    }

    /** E07S4-D7: a shown listing whose KT-1 visit date changed, came or went: each marked with the run's time. */
    @Test
    void evaluate_visitDateChanged_marks() {
        List<String> ids = firstSight(3);
        LocalDate dateA = LocalDate.of(2026, 11, 20);
        LocalDate dateB = LocalDate.of(2026, 11, 25);
        listings.putFingerprint(ids.get(0), new PublicFingerprint(true, 7, dateA));
        listings.putFingerprint(ids.get(1), new PublicFingerprint(true, 7, null));
        listings.putFingerprint(ids.get(2), new PublicFingerprint(true, 7, dateA));
        units.availability(new UnitAvailabilityFacts(unitOf(1), "P101", "AVAILABLE", false, List.of("RV1")));
        units.availability(new UnitAvailabilityFacts(unitOf(2), "P102", "AVAILABLE", false, List.of("RV2")));

        service(listings, rights, units, new StubVisitDatePort().withDate("RV1", dateB).withDate("RV2", dateB),
                new NoDatabaseTransactions(), outbox, 250).runOnceAt(now);

        assertAll(
                () -> assertEquals(ids.stream().map(id -> "markPublicChanged " + id).toList(),
                        callsNamed(listings, "markPublicChanged")),
                () -> assertEquals(List.of(now, now, now), listings.markedTimes()),
                () -> assertEquals(ids.stream().map(ListingChangedEvent::now).toList(), outbox.events()));
    }

    /** E07S4-D7: a listing hidden now has no public data to date, whatever date its last picture held. */
    @Test
    void evaluate_shownToHidden_notMarked() {
        List<String> ids = storedVisible(2);
        listings.putFingerprint(ids.get(1), new PublicFingerprint(true, 7, LocalDate.of(2026, 11, 20)));
        units.availability(new UnitAvailabilityFacts(unitOf(1), "P101", "OCCUPIED", false));
        units.availability(new UnitAvailabilityFacts(unitOf(2), "P102", "OCCUPIED", false));

        service(250).runOnceAt(now);

        assertAll(
                () -> assertEquals(List.of(), callsNamed(listings, "markPublicChanged")),
                () -> assertEquals(Map.of(ids.get(0), new PublicFingerprint(false, 7), ids.get(1),
                        new PublicFingerprint(false, 7)), listings.fingerprints()),
                () -> assertEquals(ids.stream().map(ListingChangedEvent::now).toList(), outbox.events()));
    }

    /**
     * E07S4-D7, its named limit: without an earlier picture (never evaluated, or deleted by E05's signal) the job cannot
     * say that the public data changed, so it signals and does not mark, also when the listing has a visit date.
     */
    @Test
    void evaluate_firstSight_notMarked() {
        List<String> ids = firstSight(2);
        units.availability(new UnitAvailabilityFacts(unitOf(2), "P102", "AVAILABLE", false, List.of("RV2")));

        service(listings, rights, units, new StubVisitDatePort().withDate("RV2", LocalDate.of(2026, 11, 25)),
                new NoDatabaseTransactions(), outbox, 250).runOnceAt(now);

        assertAll(
                () -> assertEquals(List.of(), callsNamed(listings, "markPublicChanged")),
                () -> assertEquals(Set.copyOf(ids), listings.fingerprints().keySet()),
                () -> assertEquals(ids.stream().map(ListingChangedEvent::now).toList(), outbox.events()));
    }

    /** E07S4-D7: an internal edit moves the row version alone: signalled as today, never a public change. */
    @Test
    void evaluate_rowVersionAloneChanged_notMarked() {
        String listing = firstSight(1).getFirst();
        listings.putFingerprint(listing, new PublicFingerprint(true, 6));

        service(250).runOnceAt(now);

        assertAll(
                () -> assertEquals(List.of(), callsNamed(listings, "markPublicChanged")),
                () -> assertEquals(new PublicFingerprint(true, 7), listings.fingerprints().get(listing)),
                () -> assertEquals(List.of(ListingChangedEvent.now(listing)), outbox.events()));
    }

    // ==================== listing-publish E06-S14: the photo labels the page may show (spec 5.6, N-3) ====================

    /**
     * E06S14-D3: the owner takes the exterior item back while the listing stays visible: one save and one signal, by which
     * the copies follow; the next run, the labels stored, neither.
     */
    @Test
    void evaluate_shownLabelsChange_signalsOnce() {
        String listing = firstSight(1).getFirst();
        PublicFingerprint both = new PublicFingerprint(true, 7, null, true, true);
        PublicFingerprint interiorAlone = new PublicFingerprint(true, 7, null, true, false);
        listings.putFingerprint(listing, both);
        photosOf(1, true, false);
        ListingEvaluationService service = service(PUBLICATION_ON);

        service.runOnceAt(now);
        List<OutboxEvent> eventsOfFirst = outbox.events();
        service.runOnceAt(now);

        assertAll(
                () -> assertEquals(List.of(ListingChangedEvent.now(listing)), eventsOfFirst),
                () -> assertEquals(List.of("saveFingerprint " + listing + " " + both + " " + interiorAlone),
                        callsNamed(listings, "saveFingerprint"), "the second run saves none"),
                () -> assertEquals(interiorAlone, listings.fingerprints().get(listing)),
                () -> assertEquals(eventsOfFirst, outbox.events(), "the second run signals none"));
    }

    /** Spec 5.10: with publication off no photo is shown, so the first run signals each listing whose page had some. */
    @Test
    void evaluate_switchOff_signalsOnceWhereItHadPhotos() {
        List<String> ids = storedVisible(3);
        listings.putFingerprint(ids.get(0), new PublicFingerprint(true, 7, null, true, true));
        listings.putFingerprint(ids.get(2), new PublicFingerprint(true, 7, null, false, true));
        ListingEvaluationService service = service(PhotoPublicationSettings.OFF);

        service.runOnceAt(now);
        List<OutboxEvent> eventsOfFirst = outbox.events();
        service.runOnceAt(now);

        assertAll(
                () -> assertEquals(List.of(ListingChangedEvent.now(ids.get(0)), ListingChangedEvent.now(ids.get(2))),
                        eventsOfFirst),
                () -> assertEquals(Set.of(new PublicFingerprint(true, 7)), Set.copyOf(listings.fingerprints().values())),
                () -> assertEquals(eventsOfFirst, outbox.events(), "the second run signals none"));
    }

    /** N-4: no public answer carries a photo yet, so photos that join or leave do not move the time of the last change. */
    @Test
    void evaluate_photosOnlyChange_publicTimeStays() {
        List<String> ids = storedVisible(2);
        listings.putFingerprint(ids.get(1), new PublicFingerprint(true, 7, null, true, true));
        photosOf(2, false, false);

        service(PUBLICATION_ON).runOnceAt(now);

        assertAll(
                () -> assertEquals(ids.stream().map(ListingChangedEvent::now).toList(), outbox.events(), "both signalled"),
                () -> assertEquals(List.of(), callsNamed(listings, "markPublicChanged")));
    }

    /** A hidden page shows no photo, whatever the agreement lets it show. */
    @Test
    void evaluate_hiddenListing_flagsFalse() {
        List<String> ids = firstSight(2);
        units.availability(new UnitAvailabilityFacts(unitOf(1), "P101", "OCCUPIED", false));

        service(PUBLICATION_ON).runOnceAt(now);

        assertEquals(Map.of(ids.get(0), new PublicFingerprint(false, 7, null, false, false),
                ids.get(1), new PublicFingerprint(true, 7, null, true, true)), listings.fingerprints());
    }

    /** LJ-16: another run holds the lease: the run claims and reads nothing else. */
    @Test
    void runOnceAt_leaseTaken_nothingRead() {
        firstSight(1);
        listings.holdLease("other", now.plusSeconds(30));

        service(250).runOnceAt(now);

        assertAll(
                () -> assertEquals(List.of("claimEvaluationLease"), listings.calls()),
                () -> assertEquals(List.of(List.of(), List.of()), List.of(rights.calls(), units.calls()),
                        "neither stub recorded a call"),
                () -> assertEquals(List.of(), outbox.events(), "nothing appended"));
    }

    /** LJ-17: one INFO line when something changed, none otherwise; a failed chunk's WARN line; counts only. */
    @Test
    void runOnceAt_logs_countsOnly() {
        String first = firstSight(1).getFirst();
        String second = id(2);
        List<String> holder = new ArrayList<>();
        StubUnitInventoryPort switchable = new StubUnitInventoryPort() {
            @Override
            public List<UnitAvailabilityFacts> availability(Collection<String> unitIds) {
                if (!holder.isEmpty()) {
                    throw new RuntimeException(holder.getFirst());
                }
                return super.availability(unitIds);
            }
        };
        copyFacts(List.of(first), rights, switchable);
        ListingEvaluationService service = service(listings, rights, switchable, new NoDatabaseTransactions(), outbox,
                250);

        service.runOnceAt(now);
        List<String> afterFirst = lines();
        service.runOnceAt(now);
        List<String> afterSecond = lines();
        published(2, ListingState.PUBLISHED);
        holder.add("unit read failed for " + second);
        service.runOnceAt(now);
        List<String> addedByThird = lines().subList(afterSecond.size(), lines().size());
        List<String> forbidden = List.of(first, second, unitOf(1), unitOf(2), codeOf(1), codeOf(2));

        assertAll(
                () -> assertEquals(List.of("INFO " + RUN + " listings=1 changed=1 unreadable=0 failedChunks=0 millis=*"),
                        afterFirst),
                () -> assertEquals(afterFirst, afterSecond, "nothing changed, no line added"),
                () -> assertEquals(List.of("WARN " + FAILED + " listings=2 error=RuntimeException"),
                        addedByThird.stream().filter(line -> line.startsWith("WARN")).toList()),
                () -> assertEquals(List.of(), logs.list.stream().map(ILoggingEvent::getFormattedMessage)
                        .filter(line -> forbidden.stream().anyMatch(line::contains)).toList(),
                        "no line holds an id or a code"),
                () -> assertEquals(List.of(), logs.list.stream().filter(event -> event.getThrowableProxy() != null)
                        .map(ILoggingEvent::getMessage).toList(), "no line carries the exception, whose text names a unit"));
    }

    /** LJ-17, ADR-012 decision 9: a run is slow above 20 seconds. */
    @Test
    void slow_overTwentySeconds_true() {
        assertAll(
                () -> assertTrue(ListingEvaluationService.slow(20_001), "20,001 ms"),
                () -> assertFalse(ListingEvaluationService.slow(20_000), "20,000 ms"));
    }

    /** LJ-23: the signal is appended whether or not the guarded write wrote. */
    @Test
    void runOnceAt_fingerprintWriteLost_signalStillAppended() {
        String listing = firstSight(1).getFirst();
        listings.loseFingerprintWrites();
        ListingEvaluationService service = service(250);

        service.runOnceAt(now);
        service.runOnceAt(now);

        String line = "INFO " + RUN + " listings=1 changed=1 unreadable=0 failedChunks=0 millis=*";
        assertAll(
                () -> assertEquals(List.of(ListingChangedEvent.now(listing), ListingChangedEvent.now(listing)),
                        outbox.events()),
                () -> assertEquals(List.of(line, line), lines()));
    }

    /** LJ-24: each changed listing's write then its append, in id order, whatever order the candidates come in. */
    @Test
    void runOnceAt_threeChanged_writesAndAppendsInIdOrder() {
        List<String> ids = firstSight(3);
        published(4, ListingState.PUBLISHED);
        List<String> shared = new ArrayList<>();
        InMemoryListingRepository reversed = new InMemoryListingRepository() {
            @Override
            public List<PublicationCandidate> findPublicationCandidates(Collection<String> listingIds) {
                return super.findPublicationCandidates(listingIds).reversed();
            }

            @Override
            public boolean saveFingerprint(String listingId, PublicFingerprint readOrNull, PublicFingerprint next,
                                           Instant evaluatedAt) {
                shared.add("write " + listingId);
                return super.saveFingerprint(listingId, readOrNull, next, evaluatedAt);
            }
        };
        moveWorldTo(reversed, List.of(ids.get(0), ids.get(1), ids.get(2), id(4)));
        reversed.putFingerprint(id(4), new PublicFingerprint(true, 7));
        RecordingEventOutboxPort appends = new RecordingEventOutboxPort() {
            @Override
            public void append(OutboxEvent event) {
                shared.add("append " + event.aggregateId());
                super.append(event);
            }
        };

        service(reversed, rights, units, new NoDatabaseTransactions(), appends, 250).runOnceAt(now);

        assertEquals(List.of("write " + ids.get(0), "append " + ids.get(0), "write " + ids.get(1),
                "append " + ids.get(1), "write " + ids.get(2), "append " + ids.get(2)), shared);
    }

    /**
     * Review Focus 1: the first chunk's commit fails: counted as a failed chunk with its WARN line, the next chunk still
     * runs and the lease is released.
     */
    @Test
    void runOnceAt_chunkCommitFails_countedNextChunkRuns() {
        List<String> ids = firstSight(2);
        CommitFailing transactions = new CommitFailing(2);

        RuntimeException escaped = escapedFrom(() -> service(listings, rights, units, transactions, outbox, 1)
                .runOnceAt(now));

        ListingChangedEventMatcher second = new ListingChangedEventMatcher(ids.get(1));
        assertAll(
                () -> assertNull(escaped, "nothing escaped the run"),
                () -> assertEquals(List.of(ListingChangedEvent.now(ids.get(1))), second.in(outbox.events()),
                        "the second chunk ran"),
                () -> assertEquals(List.of("WARN " + FAILED + " listings=1 error=TransactionSystemException"),
                        warnLines()),
                () -> assertEquals(List.of("INFO " + RUN + " listings=2 changed=1 unreadable=0 failedChunks=1 millis=*"),
                        infoLines()),
                () -> assertEquals(now, listings.leaseUntil(), "the lease released"));
    }

    /** Review Focus 2: a listing gone between its page and its chunk: the others evaluated, no failure, no signal. */
    @Test
    void runOnceAt_listingGoneBeforeItsChunk_othersEvaluated() {
        List<String> ids = firstSight(3);
        InMemoryListingRepository gone = new InMemoryListingRepository() {
            @Override
            public List<PublicationCandidate> findPublicationCandidates(Collection<String> listingIds) {
                return super.findPublicationCandidates(listingIds).stream()
                        .filter(candidate -> !candidate.row().listingId().equals(ids.get(1))).toList();
            }
        };
        moveWorldTo(gone, ids);

        service(gone, rights, units, new NoDatabaseTransactions(), outbox, 250).runOnceAt(now);

        assertAll(
                () -> assertEquals(List.of(ListingChangedEvent.now(ids.get(0)), ListingChangedEvent.now(ids.get(2))),
                        outbox.events()),
                () -> assertEquals(List.of(), warnLines(), "no failed chunk"));
    }

    /** Review Focus 3: every fact of a chunk unreadable: all stored not visible and signalled, no failed chunk. */
    @Test
    void runOnceAt_everyFactUnreadable_allHiddenNoFailedChunk() {
        List<String> ids = storedVisible(3);
        for (int n = 0; n < 3; n++) {
            rights.review(reviewOf(n, false, false, List.of("SOMETHING_NEW"), terms()));
        }

        service(250).runOnceAt(now);

        Map<String, PublicFingerprint> hidden = new HashMap<>();
        ids.forEach(id -> hidden.put(id, new PublicFingerprint(false, 7)));
        assertAll(
                () -> assertEquals(ids.stream().map(ListingChangedEvent::now).toList(), outbox.events()),
                () -> assertEquals(hidden, listings.fingerprints()),
                () -> assertEquals(List.of("INFO " + RUN + " listings=3 changed=3 unreadable=3 failedChunks=0 millis=*"),
                        infoLines()),
                () -> assertEquals(List.of(), warnLines(), "no failed chunk"));
    }

    /** Plan E06S7c-P10: a chunk size outside 1 to 250 is refused. */
    @Test
    void new_chunkSizeOutsideOneTo250_refused() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> service(0)),
                () -> assertThrows(IllegalArgumentException.class, () -> service(251)));
    }

    /**
     * Spec A-1, E06S7c-D2 step 1: the bean's constructor pages by 250 and claims a lease of one minute with a new token
     * at every run.
     */
    @Test
    void runOnceAt_twoRunsOfTheBean_pagesOf250LeaseOfOneMinuteNewToken() {
        firstSight(1);
        ListingEvaluationService bean = new ListingEvaluationService(listings,
                new DisplayConditionsAssembler(rights, units, listings), new VisitDateAssembler(new StubVisitDatePort()),
                new RecordingAgreementEndUseCase(), outbox, PhotoPublicationSettings.OFF,
                new TransactionTemplate(new NoDatabaseTransactions()));

        bean.runOnceAt(now);
        bean.runOnceAt(now.plusSeconds(30));

        List<String> tokens = listings.claims().stream().map(Map.Entry::getKey).toList();
        assertAll(
                () -> assertEquals(List.of(now.plus(Duration.ofMinutes(1)), now.plusSeconds(30).plus(Duration.ofMinutes(1))),
                        listings.claims().stream().map(Map.Entry::getValue).toList(), "the leases' ends"),
                () -> assertEquals(2, new HashSet<>(tokens).size(), "a new token per run"),
                () -> assertEquals(List.of(true, true), tokens.stream().map(ListingEvaluationServiceTest::isUuid).toList(),
                        "each token a UUID"),
                () -> assertEquals(List.of("findPublishedListingIdsAfter null 250", "findPublishedListingIdsAfter null 250"),
                        pageCalls(listings)));
    }

    /** Plan E06S7c-P4: a page read that fails ends the run; the lease is released and the RUN line written. */
    @Test
    void runOnceAt_pageReadFails_leaseReleasedExceptionPropagates() {
        List<String> ids = firstSight(3);
        IllegalStateException down = new IllegalStateException("the page read failed");
        InMemoryListingRepository failingSecondPage = new InMemoryListingRepository() {
            private int pages;

            @Override
            public List<String> findPublishedListingIdsAfter(String afterListingIdOrNull, int limit) {
                if (++pages == 2) {
                    throw down;
                }
                return super.findPublishedListingIdsAfter(afterListingIdOrNull, limit);
            }
        };
        moveWorldTo(failingSecondPage, ids);

        RuntimeException escaped = escapedFrom(() -> service(failingSecondPage, rights, units,
                new NoDatabaseTransactions(), outbox, 2).runOnceAt(now));

        assertAll(
                () -> assertSame(down, escaped),
                () -> assertEquals(now, failingSecondPage.leaseUntil(), "the lease released"),
                () -> assertEquals(List.of(ListingChangedEvent.now(ids.get(0)), ListingChangedEvent.now(ids.get(1))),
                        outbox.events()),
                () -> assertEquals(List.of("INFO " + RUN + " listings=2 changed=2 unreadable=0 failedChunks=0 millis=*"),
                        lines()));
    }

    /** SV-340 (4): a page read that answers nothing is a broken read, not an empty last page; the lease is released. */
    @Test
    void runOnceAt_pageReadAnswersNothing_illegalStateLeaseReleased() {
        InMemoryListingRepository answeringNothing = new InMemoryListingRepository() {
            @Override
            public List<String> findPublishedListingIdsAfter(String afterListingIdOrNull, int limit) {
                super.findPublishedListingIdsAfter(afterListingIdOrNull, limit);
                return null;
            }
        };
        moveWorldTo(answeringNothing, firstSight(1));

        RuntimeException escaped = escapedFrom(() -> service(answeringNothing, rights, units,
                new NoDatabaseTransactions(), outbox, 250).runOnceAt(now));

        assertAll(
                () -> assertEquals(IllegalStateException.class, escaped.getClass()),
                () -> assertEquals("a page read answered nothing", escaped.getMessage()),
                () -> assertEquals(now, answeringNothing.leaseUntil(), "the lease released"),
                () -> assertEquals(List.of(), outbox.events()));
    }

    /** Plan E06S7c-P4: a claim that fails ends the run before the walk: nothing read, nothing released. */
    @Test
    void runOnceAt_claimFails_exceptionPropagatesNoRelease() {
        firstSight(1);
        IllegalStateException down = new IllegalStateException("the claim failed");
        InMemoryListingRepository failingClaim = new InMemoryListingRepository() {
            @Override
            public boolean claimEvaluationLease(String token, Instant at, Instant until) {
                super.claimEvaluationLease(token, at, until);
                throw down;
            }
        };

        RuntimeException escaped = escapedFrom(() -> service(failingClaim, rights, units, new NoDatabaseTransactions(),
                outbox, 250).runOnceAt(now));

        assertAll(
                () -> assertSame(down, escaped),
                () -> assertEquals(List.of("claimEvaluationLease"), failingClaim.calls(), "no page read, no release"));
    }

    /** Plan E06S7c-P4: a release that fails still writes the RUN line, then propagates. */
    @Test
    void runOnceAt_releaseFails_exceptionPropagatesRunLineWritten() {
        String listing = firstSight(1).getFirst();
        IllegalStateException down = new IllegalStateException("the release failed");
        InMemoryListingRepository failingRelease = new InMemoryListingRepository() {
            @Override
            public void releaseEvaluationLease(String token, Instant at) {
                throw down;
            }
        };
        moveWorldTo(failingRelease, List.of(listing));

        RuntimeException escaped = escapedFrom(() -> service(failingRelease, rights, units,
                new NoDatabaseTransactions(), outbox, 250).runOnceAt(now));

        assertAll(
                () -> assertSame(down, escaped),
                () -> assertEquals(List.of(ListingChangedEvent.now(listing)), outbox.events()),
                () -> assertEquals(List.of("INFO " + RUN + " listings=1 changed=1 unreadable=0 failedChunks=0 millis=*"),
                        lines()));
    }

    /**
     * listing-publish E06-S9 spec E06S9-D9: under the lease and before the walk, the pass reads pages of the ended
     * listings by the chunk size, from no cursor, then after each full page's last id, archives each ended id of a page
     * and stops at the page that is not full; then the walk reads its first page.
     */
    @Test
    void archivePass_beforeWalk_pagesUntilNotFull() {
        firstSight(1);
        List<String> order = new ArrayList<>();
        RecordingAgreementEndUseCase ends = new RecordingAgreementEndUseCase() {
            @Override
            public EndedListingsPage endedAfter(String afterIdOrNull, int limit, Instant at) {
                order.add("endedAfter " + afterIdOrNull + " " + limit);
                return super.endedAfter(afterIdOrNull, limit, at);
            }

            @Override
            public boolean archiveIfEnded(String listingId, Instant at) {
                order.add("archiveIfEnded " + listingId);
                return super.archiveIfEnded(listingId, at);
            }
        }.answerPages(new EndedListingsPage(List.of(id(7)), id(8), true),
                new EndedListingsPage(List.of(id(9)), id(9), false));
        InMemoryListingRepository repository = new InMemoryListingRepository() {
            @Override
            public List<String> findPublishedListingIdsAfter(String afterListingIdOrNull, int limit) {
                order.add("findPublishedListingIdsAfter " + afterListingIdOrNull + " " + limit);
                return super.findPublishedListingIdsAfter(afterListingIdOrNull, limit);
            }
        };
        moveWorldTo(repository, List.of(id(1)));

        service(ends, repository, 2).runOnceAt(now);

        List<String> pass = List.of("endedAfter null 2", "archiveIfEnded " + id(7), "endedAfter " + id(8) + " 2",
                "archiveIfEnded " + id(9));
        assertAll(
                () -> assertEquals(pass, ends.calls()),
                () -> assertEquals(pass, order.subList(0, Math.min(4, order.size())), "the pass first"),
                () -> assertEquals(List.of("findPublishedListingIdsAfter null 2"),
                        order.subList(Math.min(4, order.size()), order.size()), "then the walk"),
                () -> assertEquals(List.of(ListingChangedEvent.now(id(1))), outbox.events(), "the walk ran"),
                () -> assertEquals(List.of("INFO " + ARCHIVE_RUN + " archived=2 failed=0"), archiveLines()));
    }

    /** E06S9-D9: an archive that fails is counted and the pass goes on: the page's next listing is still archived. */
    @Test
    void archivePass_oneArchiveFails_countedNextStillArchived() {
        firstSight(1);
        RecordingAgreementEndUseCase ends = new RecordingAgreementEndUseCase()
                .answerPages(new EndedListingsPage(List.of(id(7), id(8)), id(8), true))
                .failArchive(id(7));

        RuntimeException escaped = escapedFrom(() -> service(ends, listings, 2).runOnceAt(now));

        assertAll(
                () -> assertNull(escaped, "nothing escaped the run"),
                () -> assertEquals(List.of("endedAfter null 2", "archiveIfEnded " + id(7), "archiveIfEnded " + id(8),
                        "endedAfter " + id(8) + " 2"), ends.calls()),
                () -> assertEquals(List.of("INFO " + ARCHIVE_RUN + " archived=1 failed=1"), archiveLines()),
                () -> assertEquals(List.of(ListingChangedEvent.now(id(1))), outbox.events(), "the walk ran"),
                () -> assertEquals(now, listings.leaseUntil(), "the lease released"));
    }

    /**
     * E06S9-D9: a page read that fails is counted and ends the pass for this run; the walk still runs, and the next run
     * starts the pass again from no cursor.
     */
    @Test
    void archivePass_pageFails_countedPassEndsWalkRuns() {
        firstSight(1);
        RecordingAgreementEndUseCase ends = new RecordingAgreementEndUseCase()
                .answerPages(new EndedListingsPage(List.of(id(7)), id(8), true),
                        new EndedListingsPage(List.of(id(9)), id(9), false))
                .failPage(1);
        ListingEvaluationService service = service(ends, listings, 2);

        RuntimeException escaped = escapedFrom(() -> service.runOnceAt(now));
        List<String> firstRun = ends.calls();
        List<String> firstLines = archiveLines();
        List<OutboxEvent> firstEvents = outbox.events();
        service.runOnceAt(now);

        assertAll(
                () -> assertNull(escaped, "nothing escaped the run"),
                () -> assertEquals(List.of("endedAfter null 2", "archiveIfEnded " + id(7), "endedAfter " + id(8) + " 2"),
                        firstRun),
                () -> assertEquals(List.of("INFO " + ARCHIVE_RUN + " archived=1 failed=1"), firstLines),
                () -> assertEquals(List.of(ListingChangedEvent.now(id(1))), firstEvents, "the walk ran"),
                () -> assertEquals(now, listings.leaseUntil(), "the lease released"),
                () -> assertEquals(List.of("endedAfter null 2"), ends.calls().subList(firstRun.size(),
                        ends.calls().size()), "the next run's pass from no cursor"));
    }

    /**
     * Review Focus 4, E06S9-D9: the last listing of a full page fails to archive: the next page starts after its id (the
     * cursor is the page's last id read, not the last archived), so each listing is tried once and the rest archived.
     */
    @Test
    void archivePass_lastOfFullPageFails_nextPageAfterIt() {
        RecordingAgreementEndUseCase ends = new RecordingAgreementEndUseCase()
                .answerPages(new EndedListingsPage(List.of(id(7), id(8)), id(8), true),
                        new EndedListingsPage(List.of(id(9)), id(9), false))
                .failArchive(id(8));

        service(ends, listings, 2).runOnceAt(now);

        assertAll(
                () -> assertEquals(List.of("endedAfter null 2", "archiveIfEnded " + id(7), "archiveIfEnded " + id(8),
                        "endedAfter " + id(8) + " 2", "archiveIfEnded " + id(9)), ends.calls()),
                () -> assertEquals(List.of("INFO " + ARCHIVE_RUN + " archived=2 failed=1"), archiveLines()));
    }

    /**
     * E06S9-D9: the pass's line only when a count is not zero (an ended listing found archived already counts nothing),
     * with counts only: no line holds a listing id.
     */
    @Test
    void archivePass_counts_logLineOnlyWhenNotZero() {
        RecordingAgreementEndUseCase ends = new RecordingAgreementEndUseCase() {
            @Override
            public boolean archiveIfEnded(String listingId, Instant at) {
                return super.archiveIfEnded(listingId, at) && !listingId.equals(id(7));
            }
        }.answerPages(new EndedListingsPage(List.of(id(7)), id(7), false),
                new EndedListingsPage(List.of(), null, false),
                new EndedListingsPage(List.of(id(8)), id(8), false));
        ListingEvaluationService service = service(ends, listings, 2);

        service.runOnceAt(now);
        List<String> afterFirst = archiveLines();
        service.runOnceAt(now);
        List<String> afterSecond = archiveLines();
        service.runOnceAt(now);

        assertAll(
                () -> assertEquals(List.of(), afterFirst, "nothing archived, nothing failed: no line"),
                () -> assertEquals(List.of(), afterSecond, "an empty page: no line"),
                () -> assertEquals(List.of("INFO " + ARCHIVE_RUN + " archived=1 failed=0"), archiveLines()),
                () -> assertEquals(List.of(), logs.list.stream().map(ILoggingEvent::getFormattedMessage)
                        .filter(line -> line.contains(id(7)) || line.contains(id(8))).toList(),
                        "no line holds an id"));
    }

    /** E06S9-D9: another run holds the lease: the pass reads and archives nothing. */
    @Test
    void archivePass_leaseTaken_nothingArchived() {
        listings.holdLease("other", now.plusSeconds(30));
        RecordingAgreementEndUseCase ends = new RecordingAgreementEndUseCase()
                .answerPages(new EndedListingsPage(List.of(id(7)), id(7), false));

        service(ends, listings, 250).runOnceAt(now);

        assertAll(
                () -> assertEquals(List.of(), ends.calls(), "no page read, no archive"),
                () -> assertEquals(List.of(), archiveLines()));
    }

    /**
     * brokerage-agreement E05-S12 spec S12-D10: one run judges at its own instant: two pages and two archives of the
     * archive pass, and the two chunks of the walk.
     */
    @Test
    void run_archiveAndDisplayPass_oneInstant() {
        firstSight(3);
        RecordingAgreementEndUseCase ends = new RecordingAgreementEndUseCase()
                .answerPages(new EndedListingsPage(List.of(id(7)), id(8), true),
                        new EndedListingsPage(List.of(id(9)), id(9), false));

        service(ends, listings, 2).runOnceAt(now);

        assertAll(
                () -> assertEquals(Collections.nCopies(4, now), ends.instants(), ends.calls().toString()),
                () -> assertEquals(Collections.nCopies(2, now), rights.instants(), rights.calls().toString()));
    }

    /**
     * ST-17 (E06S9-D15, SV-340 item 4): the walk fails and the release fails too: the walk's exception is thrown, with the
     * release's added to it as suppressed.
     */
    @Test
    void runOnceAt_walkAndReleaseFail_releaseSuppressed() {
        IllegalStateException walkDown = new IllegalStateException("the page read failed");
        IllegalStateException releaseDown = new IllegalStateException("the release failed");
        InMemoryListingRepository failing = new InMemoryListingRepository() {
            @Override
            public List<String> findPublishedListingIdsAfter(String afterListingIdOrNull, int limit) {
                throw walkDown;
            }

            @Override
            public void releaseEvaluationLease(String token, Instant at) {
                throw releaseDown;
            }
        };

        RuntimeException escaped = escapedFrom(() -> service(failing, rights, units, new NoDatabaseTransactions(),
                outbox, 250).runOnceAt(now));

        assertAll(
                () -> assertSame(walkDown, escaped),
                () -> assertEquals(List.of(releaseDown), List.of(walkDown.getSuppressed())));
    }

    // ---- the world: published listings in the fakes, as ListingPublicQueryServiceTest builds them

    private static final String READ_WRITE = "read-write " + TransactionDefinition.ISOLATION_READ_COMMITTED;
    private static final String READ_ONLY = "read-only";

    private ListingEvaluationService service(int chunkSize) {
        return service(listings, rights, units, new NoDatabaseTransactions(), outbox, chunkSize);
    }

    private static ListingEvaluationService service(InMemoryListingRepository repository, AdvertisingRightPort rightPort,
                                                    UnitInventoryPort unitPort, PlatformTransactionManager manager,
                                                    RecordingEventOutboxPort events, int chunkSize) {
        return new ListingEvaluationService(repository, new DisplayConditionsAssembler(rightPort, unitPort, repository),
                new VisitDateAssembler(new StubVisitDatePort()), new RecordingAgreementEndUseCase(), events,
                PhotoPublicationSettings.OFF, new TransactionTemplate(manager), chunkSize);
    }

    /** The six-argument {@code service} above, reading the visit dates through the port given. */
    private static ListingEvaluationService service(InMemoryListingRepository repository, AdvertisingRightPort rightPort,
                                                    UnitInventoryPort unitPort, VisitDatePort visitDates,
                                                    PlatformTransactionManager manager, RecordingEventOutboxPort events,
                                                    int chunkSize) {
        return new ListingEvaluationService(repository, new DisplayConditionsAssembler(rightPort, unitPort, repository),
                new VisitDateAssembler(visitDates), new RecordingAgreementEndUseCase(), events,
                PhotoPublicationSettings.OFF, new TransactionTemplate(manager), chunkSize);
    }

    /** The service over the class's stubs and outbox, the repository and the archive pass's double given. */
    private ListingEvaluationService service(RecordingAgreementEndUseCase ends, InMemoryListingRepository repository,
                                             int chunkSize) {
        return new ListingEvaluationService(repository, new DisplayConditionsAssembler(rights, units, repository),
                new VisitDateAssembler(new StubVisitDatePort()), ends, outbox, PhotoPublicationSettings.OFF,
                new TransactionTemplate(new NoDatabaseTransactions()), chunkSize);
    }

    /** The service over the class's stubs, with photo publication as given. */
    private ListingEvaluationService service(PhotoPublicationSettings photos) {
        return new ListingEvaluationService(listings, new DisplayConditionsAssembler(rights, units, listings),
                new VisitDateAssembler(new StubVisitDatePort()), new RecordingAgreementEndUseCase(), outbox, photos,
                new TransactionTemplate(new NoDatabaseTransactions()), 250);
    }

    /** E05's review of listing {@code n} allows, with the two photo items given. */
    private void photosOf(int n, boolean interior, boolean exterior) {
        rights.review(new AdvertisingReviewFacts(unitOf(n), agreementOf(n), false, true, List.of(), null, interior,
                exterior, terms(), null, null));
    }

    /** The lines of the archive pass. */
    private List<String> archiveLines() {
        return lines().stream().filter(line -> line.contains(ARCHIVE_RUN)).toList();
    }

    /** Listings 1 to {@code count}, Published, never evaluated (no stored fingerprint), every condition holding. */
    private List<String> firstSight(int count) {
        List<String> ids = new ArrayList<>();
        for (int n = 1; n <= count; n++) {
            ids.add(published(n, ListingState.PUBLISHED));
        }
        return ids;
    }

    /** As {@link #firstSight}, with a stored fingerprint that says visible at the row version 7. */
    private List<String> storedVisible(int count) {
        List<String> ids = firstSight(count);
        ids.forEach(id -> listings.putFingerprint(id, new PublicFingerprint(true, 7)));
        return ids;
    }

    /** Listing {@code n} stored in the state given with its live revision, its publication row and holding facts. */
    private String published(int n, ListingState state) {
        putListing(listings, n, state);
        rights.review(reviewOf(n - 1, false, true, List.of(), terms()));
        units.availability(new UnitAvailabilityFacts(unitOf(n), "P10" + n, "AVAILABLE", false));
        listings.putFreshness(id(n), new FreshnessSummary(FreshnessPolicy.today(now).minusDays(3), true), null);
        return id(n);
    }

    private static void putListing(InMemoryListingRepository repository, int n, ListingState state) {
        ListingRevision live = ListingRevision.load("R" + n, 1, RevisionStatus.LIVE, "S1", CREATED, CREATED,
                RevisionFixtures.completeContent(), RevisionFixtures.inEffectTerms(), RevisionFixtures.unitSnapshot(),
                CREATED, "S1", null, CREATED, null, true);
        Listing listing = Listing.load(id(n), ListingCode.of(codeOf(n)), unitOf(n), TransactionType.LONG_TERM_RENT,
                agreementOf(n), state, "S1", CREATED, CREATED, 7L, List.of(live));
        repository.put(listing);
        repository.putPublication(ListingPublication.of(listing, live).orElseThrow());
    }

    /** The same listings, summaries and publications in another repository (a test subclass of the fake). */
    private void moveWorldTo(InMemoryListingRepository repository, List<String> ids) {
        for (String id : ids) {
            int n = Integer.parseInt(id.substring(id.length() - 1));
            putListing(repository, n, ListingState.PUBLISHED);
            repository.putFreshness(id, listings.findFreshnessSummary(id), null);
        }
    }

    /** The reviews and units of the listings given, in other stubs. */
    private void copyFacts(List<String> ids, StubAdvertisingRightPort rightPort, StubUnitInventoryPort unitPort) {
        for (String id : ids) {
            int n = Integer.parseInt(id.substring(id.length() - 1));
            rightPort.review(reviewOf(n - 1, false, true, List.of(), terms()));
            unitPort.availability(new UnitAvailabilityFacts(unitOf(n), "P10" + n, "AVAILABLE", false));
        }
    }

    private static String id(int n) {
        return "01EVAX000000000000000000" + "0" + n;
    }

    private static String unitOf(int n) {
        return "01UNIT000000000000000000" + "0" + n;
    }

    private static String agreementOf(int n) {
        return "01AGRE000000000000000000" + "0" + n;
    }

    private static String codeOf(int n) {
        return "TD-2345-67" + "ABCDEFGHJK".charAt(n) + "A";
    }

    /** E05's answer for listing {@code index + 1}'s own pair. */
    private static AdvertisingReviewFacts reviewOf(int index, boolean ended, boolean allowed, List<String> groups,
                                                   AgreementTermsFacts.Terms inEffectOrNull) {
        return new AdvertisingReviewFacts(unitOf(index + 1), agreementOf(index + 1), ended, allowed, groups, null, true,
                true, inEffectOrNull, null, null);
    }

    private static AgreementTermsFacts.Terms terms() {
        return DisplayConditionsAssemblerTest.snapshotTerms();
    }

    private static AgreementTermsFacts.Terms otherTerms() {
        AgreementTermsFacts.Terms known = terms();
        return new AgreementTermsFacts.Terms(9_000_000L, known.depositBasisOrNull(), known.depositMonthsOrNull(),
                known.depositAmountOrNull(), known.minimumTermMonthsOrNull(), known.paymentPeriodMonthsOrNull(),
                known.fees());
    }

    private InMemoryListingRepository pageSizesInto(List<Integer> sizes) {
        return new InMemoryListingRepository() {
            @Override
            public List<String> findPublishedListingIdsAfter(String afterListingIdOrNull, int limit) {
                List<String> page = super.findPublishedListingIdsAfter(afterListingIdOrNull, limit);
                sizes.add(page.size());
                return page;
            }
        };
    }

    private static StubAdvertisingRightPort sizedRights(List<Integer> sizes) {
        return new StubAdvertisingRightPort() {
            @Override
            public List<AdvertisingReviewFacts> reviews(Collection<UnitAgreementPair> pairs, Instant at) {
                sizes.add(pairs.size());
                return super.reviews(pairs, at);
            }
        };
    }

    private static StubUnitInventoryPort sizedUnits(List<Integer> sizes) {
        return new StubUnitInventoryPort() {
            @Override
            public List<UnitAvailabilityFacts> availability(Collection<String> unitIds) {
                sizes.add(unitIds.size());
                return super.availability(unitIds);
            }
        };
    }

    /** Throws a RuntimeException holding the message given on the call of that number. */
    private static StubUnitInventoryPort failingOnCall(int failing, String message) {
        return new StubUnitInventoryPort() {
            private int calls;

            @Override
            public List<UnitAvailabilityFacts> availability(Collection<String> unitIds) {
                if (++calls == failing) {
                    throw new RuntimeException(message);
                }
                return super.availability(unitIds);
            }
        };
    }

    /** Records each begun transaction as read-only, or read-write with its isolation level. */
    private static NoDatabaseTransactions recording(List<String> transactions) {
        return new NoDatabaseTransactions() {
            @Override
            protected void doBegin(Object transaction, TransactionDefinition definition) {
                super.doBegin(transaction, definition);
                transactions.add(definition.isReadOnly() ? READ_ONLY
                        : "read-write " + definition.getIsolationLevel());
            }
        };
    }

    /** Fails the commit of the read-write READ COMMITTED transaction of that number (the first is the claim). */
    private static final class CommitFailing extends NoDatabaseTransactions {

        private final int failing;
        private int readWrite;
        private Object failingTransaction;

        CommitFailing(int failing) {
            this.failing = failing;
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            super.doBegin(transaction, definition);
            if (!definition.isReadOnly()
                    && definition.getIsolationLevel() == TransactionDefinition.ISOLATION_READ_COMMITTED
                    && ++readWrite == failing) {
                failingTransaction = transaction;
            }
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            if (status.getTransaction() == failingTransaction) {
                throw new TransactionSystemException("the commit failed");
            }
        }
    }

    /** The events of one listing among those appended. */
    private record ListingChangedEventMatcher(String listingId) {

        List<OutboxEvent> in(List<OutboxEvent> events) {
            return events.stream().filter(event -> event.equals(ListingChangedEvent.now(listingId))).toList();
        }
    }

    private static List<String> pageCalls(InMemoryListingRepository repository) {
        return callsNamed(repository, "findPublishedListingIdsAfter");
    }

    private static List<String> callsNamed(InMemoryListingRepository repository, String method) {
        return repository.calls().stream().filter(call -> call.startsWith(method + " ")).toList();
    }

    /** Each captured line as "LEVEL message", its duration written as {@code millis=*}. */
    private List<String> lines() {
        return logs.list.stream().map(event -> event.getLevel() + " "
                + event.getFormattedMessage().replaceAll("millis=\\d+", "millis=*")).toList();
    }

    private List<String> warnLines() {
        return lines().stream().filter(line -> line.startsWith("WARN ")).toList();
    }

    private List<String> infoLines() {
        return lines().stream().filter(line -> line.startsWith("INFO ")).toList();
    }

    private static RuntimeException escapedFrom(Runnable act) {
        try {
            act.run();
            return null;
        } catch (RuntimeException e) {
            return e;
        }
    }

    private static boolean isUuid(String token) {
        try {
            UUID.fromString(token);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** One listing never evaluated, its facts changed by a condition, the job and the public read over one world. */
    private static final class World {

        static final String LISTING = id(1);

        final InMemoryListingRepository listings = new InMemoryListingRepository();
        final StubUnitInventoryPort units = new StubUnitInventoryPort();
        final StubAdvertisingRightPort rights = new StubAdvertisingRightPort().unitsFrom(units);
        private final LocalDate today = FreshnessPolicy.today(AppClock.currentUTC());
        private ListingState state = ListingState.PUBLISHED;
        private AdvertisingReviewFacts review = reviewOf(0, false, true, List.of(), terms());
        private UnitAvailabilityFacts unit = new UnitAvailabilityFacts(unitOf(1), "P101", "AVAILABLE", false);
        private FreshnessSummary freshness = new FreshnessSummary(today.minusDays(3), true);

        LocalDate today() {
            return today;
        }

        void review(boolean ended, boolean allowed, List<String> groups, AgreementTermsFacts.Terms inEffect) {
            review = new AdvertisingReviewFacts(unitOf(1), agreementOf(1), ended, allowed, groups,
                    ended ? today.minusDays(1) : today.plusMonths(1), true, true, inEffect, null, null);
        }

        void noReview() {
            review = null;
        }

        void unit(String availability, boolean differs) {
            unit = new UnitAvailabilityFacts(unitOf(1), "P101", availability, differs);
        }

        void noUnit() {
            unit = null;
        }

        void freshness(FreshnessSummary summary) {
            freshness = summary;
        }

        void state(ListingState stored) {
            state = stored;
        }

        void build() {
            putListing(listings, 1, state);
            if (review != null) {
                rights.review(review);
            }
            if (unit != null) {
                units.availability(unit);
            }
            listings.putFreshness(LISTING, freshness, null);
        }

        ListingEvaluationService service() {
            return ListingEvaluationServiceTest.service(listings, rights, units, new NoDatabaseTransactions(),
                    new RecordingEventOutboxPort(), 250);
        }

        boolean publicAnswersData() {
            try {
                new ListingPublicQueryService(listings, new DisplayConditionsAssembler(rights, units, listings),
                        new StubWardCatalogPort().ward(new WardFacts("20194", "Hải Vân", "WARD", "48", "Đà Nẵng")),
                        new VisitDateAssembler(new StubVisitDatePort()), ShownPhotosAssemblerTest.noPhoto())
                        .publicListing(codeOf(1));
                return true;
            } catch (ListingNotFoundException e) {
                return false;
            }
        }
    }
}
