package vn.sunvibe.listing.core.application.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import vn.sunvibe.listing.core.application.query.ListingListView;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.application.usecase.ListingListQuery;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.DisplayReason;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.testsupport.InMemoryListingRepository;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;
import vn.sunvibe.listing.core.testsupport.StubAdvertisingRightPort;
import vn.sunvibe.listing.core.testsupport.StubUnitInventoryPort;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;

/**
 * What the internal list writes to the log (listing-publish E06-S16a spec E06S16a-D4, D10; ST-10 unit part; plan
 * E06S16a-P3): one appender on the logger of the listing package, set to TRACE for the case, so every event of any
 * logger below it reaches it once. An answer whose window is full writes one INFO line of counts on the service's
 * logger; an answer that ends with a 51st row or with the candidates writes nothing.
 */
class ListingListQueryServiceLogTest {

    private static final Instant NOW = Instant.parse("2026-12-18T03:00:00Z");
    private static final String SALE = "01SALE00000000000000000001";
    private static final String OTHER_SALE = "01SALE00000000000000000002";
    private static final ListingViewer SALE_VIEWER = new ListingViewer(SALE, Set.of("ROLE_SALE"));
    private static final ListingViewer MANAGER = new ListingViewer("01MANAGER00000000000000001",
            Set.of("ROLE_SALES_MANAGER"));
    private static final LocalDate END_TO = LocalDate.of(2027, 12, 31);
    /** Two filters: matches the SALE's three Unpublished listings of the window fixture. */
    private static final ListingListQuery TWO_FILTERS = new ListingListQuery(null, null, DisplayReason.LISTING_STATE,
            null, null, null, END_TO, null);
    private static final String LINE = "^LISTING_LIST_WINDOW_FULL limited=(true|false) rows=\\d+ filters=\\d millis=\\d+$";

    private final InMemoryListingRepository listings = new InMemoryListingRepository();
    private final StubUnitInventoryPort units = new StubUnitInventoryPort();
    private final StubAdvertisingRightPort rights = new StubAdvertisingRightPort().unitsFrom(units);
    private final Logger packageLogger = (Logger) LoggerFactory.getLogger("vn.sunvibe.listing");
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Level levelBefore;

    @BeforeEach
    void attachLogs() {
        levelBefore = packageLogger.getLevel();
        packageLogger.setLevel(Level.TRACE);
        logs.start();
        packageLogger.addAppender(logs);
    }

    @AfterEach
    void detachLogs() {
        packageLogger.detachAppender(logs);
        packageLogger.setLevel(levelBefore);
    }

    private ListingListQueryService service() {
        return new ListingListQueryService(listings, rights, new DisplayConditionsAssembler(rights, units, listings));
    }

    /** Case (c), for a manager and for a SALE: one INFO line each, its counts only. */
    @Test
    void listings_windowFull_oneInfoLineCountsOnly() {
        for (int number = 1; number <= 1_001; number++) {
            boolean sales = number == 900 || number == 500 || number == 3;
            put(number, sales ? ListingState.UNPUBLISHED : ListingState.PUBLISHED, sales ? SALE : OTHER_SALE);
        }
        List<String> secrets = List.of(idOf(900), idOf(500), idOf(3), idOf(2), codeOf(900), codeOf(500), codeOf(3),
                SALE, OTHER_SALE, MANAGER.userId(), "LISTING_STATE", "2027-12-31", "2027-03-31");

        ListingListView manager = service().listingsAt(TWO_FILTERS, MANAGER, NOW);
        List<ILoggingEvent> managerLines = serviceEvents();
        logs.list.clear();
        ListingListView sale = service().listingsAt(TWO_FILTERS, SALE_VIEWER, NOW);
        List<ILoggingEvent> saleLines = serviceEvents();

        assertAll(
                () -> assertEquals(idOf(2), manager.nextCursorOrNull()),
                () -> assertEquals(idOf(3), sale.nextCursorOrNull()),
                () -> assertEquals(1, managerLines.size()),
                () -> assertEquals(Level.INFO, managerLines.getFirst().getLevel()),
                () -> assertTrue(managerLines.getFirst().getFormattedMessage().matches(LINE)),
                () -> assertTrue(managerLines.getFirst().getFormattedMessage()
                        .startsWith("LISTING_LIST_WINDOW_FULL limited=false rows=3 filters=2 millis="),
                        managerLines.getFirst().getFormattedMessage()),
                () -> assertEquals(1, saleLines.size()),
                () -> assertEquals(Level.INFO, saleLines.getFirst().getLevel()),
                () -> assertTrue(saleLines.getFirst().getFormattedMessage().matches(LINE)),
                () -> assertTrue(saleLines.getFirst().getFormattedMessage()
                        .startsWith("LISTING_LIST_WINDOW_FULL limited=true rows=3 filters=2 millis="),
                        saleLines.getFirst().getFormattedMessage()),
                () -> assertFalse(secrets.stream().anyMatch(secret -> managerLines.getFirst().getFormattedMessage()
                        .contains(secret) || saleLines.getFirst().getFormattedMessage().contains(secret))));
    }

    /** Cases (a) and (b): no event at any level from any logger of the listing package. */
    @Test
    void listings_answersAOrB_noLine() {
        for (int number = 1; number <= 60; number++) {
            put(number, ListingState.UNPUBLISHED, SALE);
        }

        ListingListView fiftyOne = service().listingsAt(TWO_FILTERS, MANAGER, NOW);
        ListingListView saleFiftyOne = service().listingsAt(TWO_FILTERS, SALE_VIEWER, NOW);
        ListingListView ended = service().listingsAt(new ListingListQuery(null, null, DisplayReason.LISTING_STATE,
                null, null, null, END_TO, fiftyOne.nextCursorOrNull()), SALE_VIEWER, NOW);

        assertAll(
                () -> assertTrue(fiftyOne.hasMore()),
                () -> assertTrue(saleFiftyOne.hasMore()),
                () -> assertFalse(ended.hasMore()),
                () -> assertEquals(10, ended.items().size()),
                () -> assertEquals(List.of(), logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList()));
    }

    private List<ILoggingEvent> serviceEvents() {
        return logs.list.stream()
                .filter(event -> event.getLoggerName().equals(ListingListQueryService.class.getName()))
                .toList();
    }

    /** A listing without a live revision whose display facts hold: Unpublished it answers the state's reason only. */
    private void put(int number, ListingState stored, String assignee) {
        String unit = "01U" + "%023d".formatted(number);
        String agreement = "01A" + "%023d".formatted(number);
        listings.put(Listing.load(idOf(number), ListingCode.of(codeOf(number)), unit, TransactionType.LONG_TERM_RENT,
                agreement, stored, assignee, CREATED, CREATED, 7L,
                List.of(RevisionFixtures.withStatus(1, RevisionStatus.NEEDS_CHANGES))));
        listings.putFreshness(idOf(number), new FreshnessSummary(FreshnessPolicy.today(NOW).minusDays(3), true), null);
        rights.standing(new AgreementStandingFacts(agreement, unit, "LONG_TERM_RENT", false, assignee));
        rights.review(new AdvertisingReviewFacts(unit, agreement, false, true, List.of(), LocalDate.of(2027, 3, 31),
                true, true, DisplayConditionsAssemblerTest.snapshotTerms(), null, null));
        units.availability(new UnitAvailabilityFacts(unit, "P" + number, "AVAILABLE", false));
    }

    private static String idOf(int number) {
        return "01L" + "%023d".formatted(number);
    }

    private static String codeOf(int number) {
        return ListingCode.draw(new Random(number)).value();
    }
}
