package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.shared.logging.CorrelationId;

/**
 * The code lookup over HTTP on PostgreSQL (listing-detail US-12; E07-S15b spec 3.1, 3.2, E07S15b-D1, D3, D8, D10, D26;
 * ST-3; LK-3, LK-4, LK-6, LK-8): the role gate, the five roles and SUPER_ADMIN through the role hierarchy, another
 * Sale's listing answered byte for byte as an unknown code, an ended agreement read Archived, the spellings and the
 * public link, the owner request code, the refused texts naming {@code code} and never the value, and no log line but
 * the security filter's and no row written by a lookup. Needs Docker.
 */
class ListingCodeLookupApiPostgresTest extends ListingArchiveApiTestBase {

	private static final String LOOKUP = ListingApiTestBase.LISTINGS + "/code-lookup";
	private static final String NO_MATCH = "{\"outcome\":\"NO_MATCH\",\"listing\":null}";
	private static final String OWNER_REQUEST = "{\"outcome\":\"OWNER_REQUEST_CODE\",\"listing\":null}";
	private static final String MALFORMED_CODE = "TD-7K3M-Q9T";
	private static final String OWNER_REQUEST_CODE = "SV-2222-2222";
	private static final String JWT_FILTER = "vn.sunvibe.auth.core.infrastructure.security.filter.JWTRequestFilter";

	@Override
	String phonePrefix() {
		return "0896";
	}

	/** Spec 3.1: no token, and a role outside the five. */
	@Test
	void getCodeLookup_noTokenOrCustomer_unauthorizedOrForbidden() throws Exception {
		assertAll(
				() -> assertCode(401, "UNAUTHORIZED", lookup(null, UNKNOWN_CODE)),
				() -> assertCode(403, "FORBIDDEN", lookup(customer, UNKNOWN_CODE)));
	}

	/**
	 * LK-3: the assigned SALE, SALE_LEADER, SALES_MANAGER, ADMIN, LISTING_REVIEWER and SUPER_ADMIN (through the role
	 * hierarchy, at the gate and in the scope) find the listing; only the Sale is the assigned one, every caller reads
	 * the same Sale's name, and no body names the Sale's id (E07S15b-D9).
	 */
	@Test
	void getCodeLookup_fiveRoles_found() throws Exception {
		String listingId = liveListing().listingId();
		String code = publicCodeOf(listingId);
		TestUser superAdmin = survey.user("Code Lookup Super Admin", "SUPER_ADMIN");
		String saleName = displayNameOf(sale);

		for (TestUser caller : List.of(sale, leader, manager, admin, reviewer, superAdmin)) {
			Result answer = lookup(caller, code);
			String who = caller.userId();
			assertEquals(200, answer.status(), who + " " + answer.rawBody());
			assertEquals("FOUND", answer.body().path("outcome").asString(), who);
			JsonNode listing = answer.body().path("listing");
			assertEquals(listingId, listing.path("listingId").asString(), who);
			assertEquals(code, listing.path("code").asString(), who);
			assertEquals(caller == sale, listing.path("assignedToViewer").asBoolean(), who);
			assertEquals(saleName, listing.path("assignedSaleName").asString(), who);
			assertFalse(answer.rawBody().contains(sale.userId()), who);
		}
	}

	/** LK-4, E07S15b-D3: another Sale's listing, an unknown code and a malformed text: three equal bodies. */
	@Test
	void getCodeLookup_otherSaleListing_sameBytesAsUnknown() throws Exception {
		String code = publicCodeOf(liveListing().listingId());

		List<String> bodies = new ArrayList<>();
		for (String text : List.of(code, UNKNOWN_CODE, MALFORMED_CODE)) {
			bodies.add(ok(lookup(otherSale, text)).response().body());
		}

		assertEquals(List.of(NO_MATCH, NO_MATCH, NO_MATCH), bodies);
	}

	/** E07S15b-D4: after E05's termination over the API, the manager finds the listing Archived, the state's reason only. */
	@Test
	void getCodeLookup_archivedListing_foundForManager() throws Exception {
		Drafting drafting = liveListing();
		terminated(drafting);

		JsonNode body = ok(lookup(manager, publicCodeOf(drafting.listingId()))).body();
		JsonNode listing = body.path("listing");
		assertAll(
				() -> assertEquals("FOUND", body.path("outcome").asString()),
				() -> assertEquals(drafting.listingId(), listing.path("listingId").asString()),
				() -> assertEquals("ARCHIVED", listing.path("state").asString()),
				() -> assertFalse(listing.path("visible").asBoolean()),
				() -> assertEquals("[\"LISTING_STATE\"]", listing.path("reasons").toString()));
	}

	/** E07S15b-D2: the code in lower case with spaces for dashes, and the public link with a query and a fragment. */
	@Test
	void getCodeLookup_spellingAndPublicLink_sameListing() throws Exception {
		String listingId = liveListing().listingId();
		String code = publicCodeOf(listingId);
		String lower = code.toLowerCase(Locale.ROOT);

		for (String text : List.of(lower.replace('-', ' '), "https://sunvibe.vn/properties/nha-" + lower + "?utm=x#top")) {
			JsonNode body = ok(lookup(manager, text)).body();
			assertEquals("FOUND", body.path("outcome").asString(), text);
			assertEquals(listingId, body.path("listing").path("listingId").asString(), text);
			assertEquals(code, body.path("listing").path("code").asString(), text);
		}
	}

	/** E07S15b-D3: an owner request code is answered as such, with no listing. */
	@Test
	void getCodeLookup_ownerRequestCode_pointerOnly() throws Exception {
		assertEquals(OWNER_REQUEST, ok(lookup(manager, OWNER_REQUEST_CODE)).response().body());
	}

	/**
	 * E07S15b-D10: a missing, a blank and a 301-character text answer 400 VALIDATION_FAILED with one entry naming
	 * {@code code}, never the value; the blank text of a CUSTOMER too, as validation runs before the role gate.
	 */
	@Test
	void getCodeLookup_missingBlankOrTooLong_validationFailedNamingCodeNoValue() throws Exception {
		String blank = "   ";
		String tooLong = "TD" + "Q".repeat(299);

		Result missing = api.get(manager, LOOKUP);
		Result blankAnswer = lookup(manager, blank);
		Result tooLongAnswer = lookup(manager, tooLong);
		Result customerBlank = lookup(customer, blank);

		assertAll(
				() -> assertValidation(missing, "code", null),
				() -> assertValidation(blankAnswer, "code", null),
				() -> assertValidation(tooLongAnswer, "code", null),
				() -> assertValidation(customerBlank, "code", null),
				() -> assertFalse(textValues(blankAnswer.body()).stream().anyMatch(text -> text.contains(blank)),
						blankAnswer.rawBody()),
				() -> assertFalse(textValues(tooLongAnswer.body()).stream().anyMatch(text -> text.contains(tooLong)),
						tooLongAnswer.rawBody()),
				() -> assertFalse(tooLongAnswer.rawBody().contains("QQQQ"), tooLongAnswer.rawBody()));
	}

	/**
	 * LK-8, E07S15b-D8, D26: six lookups (a found listing, another Sale's, an unknown code, a malformed text, an owner
	 * request code and the public link) log nothing on the loggers of listing, the integration adapters, brokerage,
	 * property, auth and acquisition (the lead's assignee), all at TRACE for the lookups, but the security filter's one
	 * DEBUG line per request, and write no row. Events are kept by the correlation id each answer carries, so another
	 * thread's lines do not count.
	 */
	@Test
	void lookups_onlyTheFilterLineNoRowWritten() throws Exception {
		String code = publicCodeOf(liveListing().listingId());
		String link = "https://sunvibe.vn/properties/nha-" + code.toLowerCase(Locale.ROOT);
		Written before = written();
		int outboxBefore = outboxCount();
		// the MDC is read on the request thread, as the event is appended
		ListAppender<ILoggingEvent> events = new ListAppender<>() {
			@Override
			protected void append(ILoggingEvent event) {
				event.prepareForDeferredProcessing();
				super.append(event);
			}
		};
		List<Logger> loggers = new ArrayList<>();
		for (String name : List.of("vn.sunvibe.listing", "vn.sunvibe.integration", "vn.sunvibe.brokerage",
				"vn.sunvibe.property", "vn.sunvibe.auth", "vn.sunvibe.acquisition")) {
			loggers.add((Logger) LoggerFactory.getLogger(name));
		}
		List<Level> levels = new ArrayList<>();
		List<String> correlationIds = new ArrayList<>();
		events.start();
		for (Logger logger : loggers) {
			levels.add(logger.getLevel());
			logger.setLevel(Level.TRACE);
			logger.addAppender(events);
		}
		try {
			correlationIds.add(ok(lookup(manager, code)).header(CorrelationId.HEADER));
			correlationIds.add(ok(lookup(otherSale, code)).header(CorrelationId.HEADER));
			correlationIds.add(ok(lookup(manager, UNKNOWN_CODE)).header(CorrelationId.HEADER));
			correlationIds.add(ok(lookup(manager, MALFORMED_CODE)).header(CorrelationId.HEADER));
			correlationIds.add(ok(lookup(manager, OWNER_REQUEST_CODE)).header(CorrelationId.HEADER));
			correlationIds.add(ok(lookup(manager, link)).header(CorrelationId.HEADER));
		} finally {
			for (int index = 0; index < loggers.size(); index++) {
				loggers.get(index).detachAppender(events);
				loggers.get(index).setLevel(levels.get(index));
			}
		}

		List<ILoggingEvent> kept = snapshot(events).stream()
				.filter(event -> correlationIds.contains(event.getMDCPropertyMap().get(CorrelationId.MDC_KEY)))
				.toList();
		assertAll(
				() -> assertEquals(6, Set.copyOf(correlationIds).size(), correlationIds.toString()),
				() -> assertEquals(correlationIds.stream().sorted().toList(),
						kept.stream().map(event -> event.getMDCPropertyMap().get(CorrelationId.MDC_KEY)).sorted()
								.toList(),
						describe(kept)),
				() -> assertTrue(kept.stream().allMatch(event -> JWT_FILTER.equals(event.getLoggerName())
						&& event.getLevel() == Level.DEBUG && "Authenticated user: {}".equals(event.getMessage())),
						describe(kept)),
				() -> assertEquals(before, written()),
				() -> assertEquals(outboxBefore, outboxCount()));
	}

	// ==================== helpers ====================

	/** The lookup of the text, URL-encoded as the value of {@code code}. */
	private Result lookup(TestUser caller, String text) throws Exception {
		return api.get(caller, LOOKUP + "?code=" + URLEncoder.encode(text, StandardCharsets.UTF_8));
	}

	private static List<ILoggingEvent> snapshot(ListAppender<ILoggingEvent> events) {
		synchronized (events) {
			return new ArrayList<>(events.list);
		}
	}

	/** Level, logger and message pattern of each event: no argument, so no value of a request is printed. */
	private static String describe(List<ILoggingEvent> events) {
		StringBuilder text = new StringBuilder();
		for (ILoggingEvent event : events) {
			text.append("\n  ").append(event.getLevel()).append(' ').append(event.getLoggerName()).append(' ')
					.append(event.getMessage());
		}
		return text.toString();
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
