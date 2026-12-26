package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import vn.sunvibe.listing.core.application.usecase.ListingPageFacts;
import vn.sunvibe.listing.core.application.usecase.ListingPageSignalUseCase;
import vn.sunvibe.outbox.OutboxConsumer.Delivery;
import vn.sunvibe.outbox.OutboxRetryPolicy;
import vn.sunvibe.shared.outbox.ListingChangedEvent;
import vn.sunvibe.shared.outbox.ListingPagesRefreshEvent;
import vn.sunvibe.shared.outbox.UnitAdvertisingChangedEvent;

/**
 * What one delivery to {@code listing-page} does, step by step (listing-detail E07-S4 spec E07S4-D1, D2, D5): the pages are
 * dropped before anything about the listing is read, a hidden listing that was live must answer 404, and whatever cannot be
 * shown to be done fails, so the outbox alerts and tries again. The use case and the web app write their calls into one
 * list. No Spring.
 */
class ListingPageSignalAdapterTest {

	private static final String LISTING = "01J000000000000000000000N1";
	private static final String OTHER = "01J000000000000000000000N2";
	private static final String CODE = "TD-7K3M-Q9TX";
	private static final String WORDS = "can-ho-chung-cu-2-phong-ngu-phuong-hai-chau";
	private static final String ASK_CODE = "code " + LISTING;
	private static final String DROP = "drop [listing-" + CODE + ", listing-sitemap]";
	private static final String ASK_FACTS = "facts " + LISTING;
	private static final String CHECK = "page " + WORDS + " " + CODE;

	private final List<String> calls = new ArrayList<>();
	private final Listings listings = new Listings();
	private final Pages pages = new Pages();
	private final ListingPageSignalAdapter adapter = new ListingPageSignalAdapter(listings, pages);
	private final ListAppender<ILoggingEvent> log = new ListAppender<>();

	@BeforeEach
	void watchTheLog() {
		log.start();
		rootLogger().addAppender(log);
	}

	@AfterEach
	void leaveTheLog() {
		rootLogger().detachAppender(log);
	}

	// ==================== the listing event ====================

	@Test
	void deliver_shown_signalsAndChecksNothing() {
		listings.facts.add(ListingPageFacts.shownNow());

		adapter.deliver(changed());

		assertEquals(List.of(ASK_CODE, DROP, ASK_FACTS), calls);
		assertEquals(List.of(), lines());
	}

	@Test
	void deliver_hiddenOnceLive_signalsThenExpects404() {
		listings.facts.add(ListingPageFacts.hiddenOnceLive(WORDS));
		pages.status = 404;

		adapter.deliver(changed());

		assertEquals(List.of(ASK_CODE, DROP, ASK_FACTS, CHECK), calls);
		assertEquals(List.of(), lines());
	}

	/** A listing whose address holds no words is checked like any other. */
	@Test
	void deliver_hiddenOnceLiveWithoutWords_checked() {
		listings.facts.add(ListingPageFacts.hiddenOnceLive(""));
		pages.status = 404;

		adapter.deliver(changed());

		assertEquals(List.of(ASK_CODE, DROP, ASK_FACTS, "page  " + CODE), calls);
	}

	@Test
	void deliver_hiddenPageStillShown_factsReadAgainThenFails() {
		for (int status : List.of(200, 308, 500, 0)) {
			calls.clear();
			log.list.clear();
			listings.facts.addAll(List.of(ListingPageFacts.hiddenOnceLive(WORDS), ListingPageFacts.hiddenOnceLive(WORDS)));
			pages.status = status;

			assertNoValue(assertThrows(IllegalStateException.class, () -> adapter.deliver(changed()), String.valueOf(status)));

			assertEquals(List.of(ASK_CODE, DROP, ASK_FACTS, CHECK, ASK_FACTS), calls);
			assertEquals(List.of("WARN LISTING_PAGE_STILL_SHOWN status=" + status), lines());
		}
	}

	@Test
	void deliver_shownAgainMeanwhile_done() {
		listings.facts.addAll(List.of(ListingPageFacts.hiddenOnceLive(WORDS), ListingPageFacts.shownNow()));
		pages.status = 200;

		adapter.deliver(changed());

		assertEquals(List.of(ASK_CODE, DROP, ASK_FACTS, CHECK, ASK_FACTS), calls);
		assertEquals(List.of(), lines());
	}

	@Test
	void deliver_neverLive_signalsOnly() {
		listings.facts.add(ListingPageFacts.neverLive());

		adapter.deliver(changed());

		assertEquals(List.of(ASK_CODE, DROP, ASK_FACTS), calls);
		assertEquals(List.of(), lines());
	}

	/** The page was dropped before the facts were asked for, so an unreadable listing is not left on show. */
	@Test
	void deliver_factsUnreadable_signalSentThenFails() {
		listings.unreadable = new IllegalStateException("the facts cannot be read");

		assertSame(listings.unreadable, assertThrows(IllegalStateException.class, () -> adapter.deliver(changed())));

		assertEquals(List.of(ASK_CODE, DROP, ASK_FACTS), calls);
	}

	@Test
	void deliver_signalFails_factsNeverRead() {
		pages.failure = new IllegalStateException("the web app did not drop the stored pages");

		assertSame(pages.failure, assertThrows(IllegalStateException.class, () -> adapter.deliver(changed())));

		assertEquals(List.of(ASK_CODE, DROP), calls);
	}

	@Test
	void deliver_unknownListing_doneWithWarning() {
		listings.code = Optional.empty();

		adapter.deliver(changed());

		assertEquals(List.of(ASK_CODE), calls);
		assertEquals(List.of("WARN LISTING_PAGE_UNKNOWN_LISTING"), lines());
	}

	// ==================== the refresh event ====================

	@Test
	void deliver_refreshEvent_tagListingsOnly() {
		adapter.deliver(refresh());

		assertEquals(List.of("drop [listings]"), calls);
		assertEquals(List.of(), lines());
	}

	@Test
	void deliver_refreshEventFails_passedOn() {
		pages.failure = new IllegalStateException("the web app did not drop the stored pages");

		assertSame(pages.failure, assertThrows(IllegalStateException.class, () -> adapter.deliver(refresh())));
	}

	// ==================== both ====================

	/** Each row has exactly one wrong part; the shape is asked first, also while the signal is off (E07S4-P4). */
	@Test
	void deliver_malformedRow_refusedNamingNoValue() {
		String type = ListingChangedEvent.TYPE;
		String refresh = ListingPagesRefreshEvent.TYPE;
		Map<String, String> payload = Map.of("listingId", LISTING);
		List<Delivery> malformed = List.of(
				row(UnitAdvertisingChangedEvent.TYPE, "listing", LISTING, payload),
				row(type, "unit", LISTING, payload),
				row(type, "listing", OTHER, payload),
				row(type, "listing", LISTING, Map.of("listingId", OTHER)),
				row(type, "listing", "no-ulid", Map.of("listingId", "no-ulid")),
				row(type, "listing", null, payload),
				row(type, "listing", LISTING, Map.of()),
				row(type, "listing", LISTING, null),
				row(type, "listing", LISTING, Map.of("unitId", LISTING)),
				row(type, "listing", LISTING, Map.of("listingId", LISTING, "unitId", OTHER)),
				row(refresh, "listing", "all", Map.of()),
				row(refresh, "listing_pages", LISTING, Map.of()),
				row(refresh, "listing_pages", null, Map.of()),
				row(refresh, "listing_pages", "all", payload),
				row(refresh, "listing_pages", "all", null));

		for (boolean on : new boolean[] { true, false }) {
			pages.on = on;
			for (Delivery delivery : malformed) {
				assertNoValue(assertThrows(IllegalArgumentException.class, () -> adapter.deliver(delivery)));
			}
		}
		assertEquals(List.of(), calls);
		assertEquals(List.of(), lines());
	}

	@Test
	void deliver_signalOff_doneWithoutCall() {
		pages.on = false;

		adapter.deliver(changed());
		adapter.deliver(refresh());

		assertEquals(List.of(), calls, "no read either");
		assertEquals(List.of(), lines());
	}

	/** A row says nothing about a removal, so every one is retried without a limit and alerts at once (E07S4-D1). */
	@Test
	void retryPolicy_isRemoval() {
		assertSame(OutboxRetryPolicy.REMOVAL, adapter.retryPolicy());
		assertEquals(List.of("listing-page", "listing-page"), List.of(ListingPageSignalAdapter.NAME, adapter.name()));
	}

	@Test
	void logs_codesAndStatusOnly() {
		listings.code = Optional.empty();
		adapter.deliver(changed());
		listings.code = Optional.of(CODE);
		listings.facts.addAll(List.of(ListingPageFacts.hiddenOnceLive(WORDS), ListingPageFacts.hiddenOnceLive(WORDS)));
		pages.status = 200;
		assertThrows(IllegalStateException.class, () -> adapter.deliver(changed()));

		assertEquals(List.of("WARN LISTING_PAGE_UNKNOWN_LISTING", "WARN LISTING_PAGE_STILL_SHOWN status=200"), lines());
		assertTrue(log.list.stream().allMatch(event -> event.getThrowableProxy() == null), "no line carries an exception");
	}

	// ==================== helpers ====================

	/** Answers the facts in the order they were added; the code is always known unless a test says otherwise. */
	private final class Listings implements ListingPageSignalUseCase {

		private final Deque<ListingPageFacts> facts = new ArrayDeque<>();
		private Optional<String> code = Optional.of(CODE);
		private RuntimeException unreadable;

		@Override
		public Optional<String> pageCode(String listingId) {
			calls.add("code " + listingId);
			return code;
		}

		@Override
		public ListingPageFacts pageFacts(String listingId) {
			calls.add("facts " + listingId);
			if (unreadable != null) {
				throw unreadable;
			}
			return facts.remove();
		}
	}

	private final class Pages extends WebListingPagesAdapter {

		private boolean on = true;
		private int status = -1;
		private RuntimeException failure;

		private Pages() {
			super(null, null, null, Timeouts.PRODUCTION);
		}

		@Override
		public boolean on() {
			return on;
		}

		@Override
		public void drop(List<String> tags) {
			calls.add("drop " + tags);
			if (failure != null) {
				throw failure;
			}
		}

		@Override
		public int pageStatus(String urlWords, String code) {
			calls.add("page " + urlWords + " " + code);
			return status;
		}
	}

	private static void assertNoValue(RuntimeException refused) {
		assertNull(refused.getCause());
		for (String value : List.of(LISTING, OTHER, CODE, WORDS, "no-ulid")) {
			assertFalse(refused.getMessage().contains(value), "holds a value");
		}
	}

	private List<String> lines() {
		return log.list.stream().map(event -> event.getLevel() + " " + event.getFormattedMessage()).toList();
	}

	private static Logger rootLogger() {
		return (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
	}

	private static Delivery changed() {
		return row(ListingChangedEvent.TYPE, "listing", LISTING, Map.of("listingId", LISTING));
	}

	private static Delivery refresh() {
		return row(ListingPagesRefreshEvent.TYPE, "listing_pages", "all", Map.of());
	}

	private static Delivery row(String type, String aggregateType, String aggregateId, Map<String, String> payload) {
		return new Delivery(7L, type, 1, aggregateType, aggregateId, payload, Instant.parse("2026-12-26T03:00:00Z"),
				"corr-00000001", 1);
	}
}
