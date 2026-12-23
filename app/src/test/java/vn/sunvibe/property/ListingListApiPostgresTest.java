package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * The internal listing list over HTTP (listing-publish US-7 AC-5, US-10 AC-4, listing BR-5; E06-S16a spec 4.1,
 * E06S16a-D1, D2, D4, D10; ST-1, ST-2, ST-10): the role gate, the five roles, the parameters that cannot be read and the
 * spellings Spring reads, the scope of each caller, a limited caller's refused cursor answered byte for byte as a
 * malformed one, a full caller's position cursor, an ended agreement read Archived, and no log line or outbox row from a
 * read. Needs Docker.
 */
class ListingListApiPostgresTest extends ListingArchiveApiTestBase {

	private static final String CORRELATION = "corr-00000001";

	@Override
	String phonePrefix() {
		return "0894";
	}

	/**
	 * ST-1: no token, and a role outside the five, with and without a readable filter. The gate is the controller's
	 * {@code @PreAuthorize} (E06S16a-D1), which Spring runs after the parameters are read, so an unreadable value is
	 * answered 400 before the role is asked, as on every endpoint gated that way.
	 */
	@Test
	void getListings_noTokenOrCustomer_unauthorizedOrForbidden() throws Exception {
		assertAll(
				() -> assertCode(401, "UNAUTHORIZED", list(null, "")),
				() -> assertCode(403, "FORBIDDEN", list(customer, "")),
				() -> assertCode(403, "FORBIDDEN", list(customer, "?state=PUBLISHED&visible=true")));
	}

	/** ST-1: SALE, SALE_LEADER, SALES_MANAGER, ADMIN and LISTING_REVIEWER each read a list. */
	@Test
	void getListings_fiveRoles_ok() throws Exception {
		for (TestUser caller : List.of(sale, leader, manager, admin, reviewer)) {
			Result answer = ok(list(caller, ""));
			assertTrue(answer.body().path("items").isArray(), answer.rawBody());
			assertTrue(answer.body().path("hasMore").isBoolean(), answer.rawBody());
		}
	}

	/**
	 * ST-1: each value that cannot be read answers 400 VALIDATION_FAILED with one entry naming its parameter, never the
	 * value. The locale forms are sent with {@code Accept-Language: en-US}: only {@code @DateTimeFormat} keeps them out.
	 */
	@Test
	void getListings_unreadableValues_validationFailedNamingParameterNoValue() throws Exception {
		List<String[]> cases = List.of(
				new String[]{"state", "FOO", null},
				new String[]{"visible", "maybe", null},
				new String[]{"reason", "X", null},
				new String[]{"reconfirmationDue", "maybe", null},
				new String[]{"takedownMarked", "x", null},
				new String[]{"agreementEndFrom", "2026-13-01", null},
				new String[]{"agreementEndFrom", "12/31/26", "en-US"},
				new String[]{"agreementEndTo", "31-12-2026", null},
				new String[]{"agreementEndTo", "12/31/26", "en-US"},
				new String[]{"cursor", "abc", null});
		for (String[] unreadable : cases) {
			String parameter = unreadable[0];
			String value = unreadable[1];
			String query = "?" + parameter + "=" + value;
			Result answer = unreadable[2] == null ? list(manager, query)
					: api.send(api.request(manager, ListingApiTestBase.LISTINGS + query)
							.header("Accept-Language", unreadable[2]).GET().build());
			assertCode(400, "VALIDATION_FAILED", answer);
			JsonNode errors = answer.body().path("errors");
			assertEquals(1, errors.size(), query + " " + answer.rawBody());
			assertEquals(parameter, errors.get(0).path("field").asString(), query);
			assertFalse(textValues(answer.body()).stream().anyMatch(text -> text.contains(value)),
					query + " " + answer.rawBody());
		}
	}

	/** Spec 4.1: an empty value reads as absent, and Spring reads {@code visible=1} as true. */
	@Test
	void getListings_emptyValuesOrSpringSpellings_readAsAbsentOrTrue() throws Exception {
		String listingId = liveListing().listingId();
		JsonNode every = ok(list(manager, "")).body().path("items");

		assertAll(
				() -> assertTrue(ids(every).contains(listingId), every.toString()),
				() -> assertEquals(every, ok(list(manager, "?state=")).body().path("items")),
				() -> assertEquals(every, ok(list(manager, "?agreementEndFrom=")).body().path("items")),
				() -> assertEquals(every, ok(list(manager, "?agreementEndTo=")).body().path("items")),
				() -> assertTrue(ids(ok(list(manager, "?visible=true")).body().path("items")).contains(listingId)),
				() -> assertEquals(ok(list(manager, "?visible=true")).body(), ok(list(manager, "?visible=1")).body()));
	}

	/** D1, listing BR-5: the assigned SALE, a manager and a reviewer list the listing; another SALE nothing of it. */
	@Test
	void getListings_scope_assigneeManagerReviewerOnly() throws Exception {
		String listingId = liveListing().listingId();

		for (TestUser reader : List.of(sale, manager, reviewer)) {
			assertTrue(ids(ok(list(reader, "")).body().path("items")).contains(listingId), reader.userId());
		}
		JsonNode other = ok(list(otherSale, "")).body();
		assertAll(
				() -> assertEquals(List.of(), ids(other.path("items"))),
				() -> assertFalse(other.toString().contains(listingId), other.toString()));
	}

	/**
	 * D4: another SALE's cursor naming an unknown id, the chain's listing or a malformed text: three 400 bodies naming
	 * {@code cursor}, byte for byte the same for one correlation id.
	 */
	@Test
	void getListings_otherSaleCursor_sameBytesAsMalformed() throws Exception {
		String listingId = liveListing().listingId();

		List<String> bodies = new ArrayList<>();
		for (String cursor : List.of(UNKNOWN, listingId, "abc")) {
			Result answer = api.send(api.request(otherSale, ListingApiTestBase.LISTINGS + "?cursor=" + cursor)
					.header("X-Correlation-Id", CORRELATION).GET().build());
			assertCode(400, "VALIDATION_FAILED", answer);
			assertEquals("cursor", answer.body().path("errors").get(0).path("field").asString(), answer.rawBody());
			bodies.add(answer.rawBody());
		}
		assertAll(
				() -> assertEquals(bodies.get(2), bodies.get(0)),
				() -> assertEquals(bodies.get(2), bodies.get(1)));
	}

	/** D4: a SALE's own listing as the cursor, and a manager's unknown id: the rows strictly below each. */
	@Test
	void getListings_ownCursorOrManagerUnknownCursor_ok() throws Exception {
		String older = liveListing().listingId();
		String newer = listingInEffect().listingId();

		List<String> belowNewer = ids(ok(list(sale, "?cursor=" + newer)).body().path("items"));
		List<String> belowUnknown = ids(ok(list(manager, "?cursor=" + UNKNOWN)).body().path("items"));

		assertAll(
				() -> assertTrue(belowNewer.contains(older), belowNewer.toString()),
				() -> assertFalse(belowNewer.contains(newer), belowNewer.toString()),
				() -> assertTrue(belowNewer.stream().allMatch(id -> id.compareTo(newer) < 0), belowNewer.toString()),
				() -> assertTrue(belowUnknown.stream().allMatch(id -> id.compareTo(UNKNOWN) < 0),
						belowUnknown.toString()));
	}

	/** D2 (1), ST-2: after E05's termination over the API, the manager reads Archived with the state's reason only. */
	@Test
	void getListings_terminatedAgreement_archivedListingStateOnly() throws Exception {
		Drafting drafting = liveListing();
		terminated(drafting);

		JsonNode item = itemOf(ok(list(manager, "")).body(), drafting.listingId());
		assertAll(
				() -> assertEquals("ARCHIVED", item.path("state").asString()),
				() -> assertEquals("[\"LISTING_STATE\"]", item.path("reasons").toString()),
				() -> assertEquals("[]", item.path("reasonGroups").toString()),
				() -> assertFalse(item.path("visible").asBoolean()),
				() -> assertTrue(item.path("conditionsRead").asBoolean()),
				() -> assertFalse(item.path("reconfirmationDue").asBoolean()),
				() -> assertEquals(List.of(drafting.listingId()),
						ids(ok(list(manager, "?state=ARCHIVED")).body().path("items")).stream()
								.filter(drafting.listingId()::equals).toList()));
	}

	/**
	 * D10, ST-10: a list read and a history read append no outbox row and write no event, at any level, on the loggers of
	 * the listing module and of the integration adapters, both set to TRACE for the two reads and restored after.
	 */
	@Test
	void reads_noLogLineNoOutboxRow() throws Exception {
		String listingId = liveListing().listingId();
		int outboxBefore = outboxCount();
		ListAppender<ILoggingEvent> events = new ListAppender<>();
		List<Logger> loggers = List.of((Logger) LoggerFactory.getLogger("vn.sunvibe.listing"),
				(Logger) LoggerFactory.getLogger("vn.sunvibe.integration"));
		List<Level> levels = new ArrayList<>();
		events.start();
		for (Logger logger : loggers) {
			levels.add(logger.getLevel());
			logger.setLevel(Level.TRACE);
			logger.addAppender(events);
		}
		try {
			ok(list(manager, ""));
			ok(api.get(manager, ListingApiTestBase.LISTINGS + "/" + listingId + "/history"));
		} finally {
			for (int index = 0; index < loggers.size(); index++) {
				loggers.get(index).detachAppender(events);
				loggers.get(index).setLevel(levels.get(index));
			}
		}

		assertAll(
				() -> assertEquals(List.of(), events.list.stream().map(ILoggingEvent::getFormattedMessage).toList()),
				() -> assertEquals(outboxBefore, outboxCount()));
	}

	// ==================== helpers ====================

	private Result list(TestUser caller, String query) throws Exception {
		return api.get(caller, ListingApiTestBase.LISTINGS + query);
	}

	private static List<String> ids(JsonNode items) {
		List<String> ids = new ArrayList<>();
		items.forEach(item -> ids.add(item.path("listingId").asString()));
		return ids;
	}

	private static JsonNode itemOf(JsonNode answer, String listingId) {
		for (JsonNode item : answer.path("items")) {
			if (listingId.equals(item.path("listingId").asString())) {
				return item;
			}
		}
		throw new AssertionError(listingId + " not in " + answer);
	}

	/** Every text value of the body but its correlation id, which the server draws. */
	private static List<String> textValues(JsonNode body) {
		List<String> texts = new ArrayList<>();
		collect(body, null, texts);
		return texts;
	}

	private static void collect(JsonNode node, String name, List<String> texts) {
		if (node.isString() && !"correlationId".equals(name)) {
			texts.add(node.asString());
		}
		node.properties().forEach(entry -> collect(entry.getValue(), entry.getKey(), texts));
		if (node.isArray()) {
			node.forEach(element -> collect(element, null, texts));
		}
	}
}
