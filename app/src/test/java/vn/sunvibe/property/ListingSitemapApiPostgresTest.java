package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.RawHttp;
import vn.sunvibe.RawHttp.Answer;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * The sitemap feed over HTTP on PostgreSQL (listing-detail E07-S4 spec 4.1, E07S4-D7, D8, D12): anonymous, the shown
 * listings by code with exactly the contract's fields and {@code no-store}; a code as {@code after} gives those after it,
 * whether its listing is shown, hidden or none; a hidden listing changes no byte of an answer and leaves the feed at
 * once; a value that is not one code is refused with the parameter's name and never the value; a ward the catalog lacks
 * fails the whole answer. The shared database may hold other shown listings: the assertions read this test's own codes.
 * Needs Docker.
 */
class ListingSitemapApiPostgresTest extends ListingArchiveApiTestBase {

	private static final String FEED = "/api/v1/public/listings/sitemap-entries";
	private static final Pattern ULID = Pattern.compile("[0-9A-HJKMNP-TV-Z]{26}");
	private static final String MARKER = "zqmarker";

	@Value("${local.server.port}")
	private int port;

	@Override
	String phonePrefix() {
		return "0823";
	}

	/** 4.1: two shown listings by code, exactly the fields of the contract with their values, no id, no-store. */
	@Test
	void get_shownListings_contractFieldsOnlyNoStore() throws Exception {
		String first = liveListing().listingId();
		String second = liveListing().listingId();
		Set<String> codes = Set.of(publicCodeOf(first), publicCodeOf(second));

		Result answer = feed("");

		assertEquals(200, answer.status(), answer.rawBody());
		List<JsonNode> own = own(answer, codes);
		List<String> expected = new ArrayList<>(List.of("no-store", "[entries, nextAfter]", "nextAfter null"));
		for (String code : codes.stream().sorted().toList()) {
			String liveAt = jdbc.queryForObject("select p.went_live_at from listing_publications p join listings l"
					+ " on l.id = p.listing_id where l.code = ?", (row, n) -> row.getTimestamp(1).toInstant(), code)
					.toString();
			expected.add("[code, lastChangedAt, provinceCode, urlWords, wardCode] " + code
					+ " nha-nguyen-can-1-phong-ngu-phuong-hai-chau " + liveAt + " 48 20242");
		}
		List<String> found = new ArrayList<>(List.of(String.valueOf(answer.header("Cache-Control")),
				sortedNames(answer.body()).toString(), "nextAfter " + answer.body().path("nextAfter")));
		own.forEach(entry -> found.add(sortedNames(entry) + " " + entry.path("code").asString() + " "
				+ entry.path("urlWords").asString() + " " + entry.path("lastChangedAt").asString() + " "
				+ entry.path("provinceCode").asString() + " " + entry.path("wardCode").asString()));
		assertEquals(expected, found);
		assertFalse(ULID.matcher(answer.response().body()).find(), "an internal id in the answer");
	}

	/** E07S4-D8: each shown code as the cursor gives the shown ones after it, never itself. */
	@Test
	void get_afterEachShownCode_theOnesAfterIt() throws Exception {
		List<String> codes = List.of(publicCodeOf(liveListing().listingId()), publicCodeOf(liveListing().listingId()),
				publicCodeOf(liveListing().listingId())).stream().sorted().toList();

		List<String> answers = new ArrayList<>();
		for (String code : codes) {
			Result answer = feed("?after=" + code);
			answers.add(answer.status() + " " + codesOf(own(answer, Set.copyOf(codes))));
		}

		assertEquals(List.of("200 " + codes.subList(1, 3), "200 " + codes.subList(2, 3), "200 []"), answers);
	}

	/**
	 * E07S4-D8, listing BR-4: a listing the SQL prefilter keeps and the display rule hides (its unit let) answers byte for
	 * byte as after its pause, which the prefilter leaves out; its code as the cursor answers 200.
	 */
	@Test
	void get_hiddenListingAdded_sameAnswer() throws Exception {
		liveListing();
		liveListing();
		Drafting hidden = liveListing();
		String hiddenCode = publicCodeOf(hidden.listingId());
		assertEquals(List.of(hiddenCode), codesOf(own(feed(""), Set.of(hiddenCode))), "shown before its unit is let");
		unitAvailability(hidden.chain().unitId(), "OCCUPIED");

		Result withHidden = feed("");
		Result afterHidden = feed("?after=" + hiddenCode);
		ok(pause(sale, hidden.listingId(), pauseBody(versionOf(hidden.listingId()), "OWNER_DEFERRAL", STOP_NOTE)));
		Result withoutHidden = feed("");

		assertEquals(List.of(200, 200, 200), List.of(withHidden.status(), afterHidden.status(), withoutHidden.status()));
		assertEquals(withoutHidden.response().body(), withHidden.response().body());
		assertFalse(withHidden.response().body().contains(hiddenCode), "the hidden listing's code in the answer");
	}

	/**
	 * Listing BR-4, BR-11: a listing leaves the feed at the read after its pause, a contact that found it not available,
	 * its confirmation deadline, its urgent unpublish and its archive, and is back after each change that shows it again.
	 */
	@Test
	void get_hiddenStates_leaveAtOnce() throws Exception {
		String listingId = liveListing().listingId();
		String code = publicCodeOf(listingId);

		List<String> found = new ArrayList<>();
		found.add("shown " + inFeed(code));
		ok(pause(sale, listingId, pauseBody(versionOf(listingId), "OWNER_DEFERRAL", STOP_NOTE)));
		found.add("paused " + inFeed(code));
		ok(resume(sale, listingId, resumptionBody(versionOf(listingId))));
		found.add("resumed " + inFeed(code));
		assertEquals(201, recordFreshness(sale, listingId, record(versionOf(listingId), "NOT_AVAILABLE", null, null))
				.status());
		found.add("not available " + inFeed(code));
		assertEquals(201, recordFreshness(sale, listingId, validRecord(versionOf(listingId))).status());
		found.add("confirmed " + inFeed(code));
		confirmedDaysAgo(listingId, 15);
		found.add("deadline passed " + inFeed(code));
		confirmedDaysAgo(listingId, 0);
		found.add("in time " + inFeed(code));
		ok(takeDown(manager, listingId, takedownBody(versionOf(listingId), "COMPLAINT", TAKEDOWN_NOTE)));
		found.add("taken down " + inFeed(code));
		ok(reinstate(reviewer, listingId, reinstatementBody(versionOf(listingId), REINSTATEMENT_NOTE)));
		found.add("reinstated " + inFeed(code));
		ok(archive(sale, listingId, archiveBody(versionOf(listingId), "OTHER", null)));
		found.add("archived " + inFeed(code));

		assertEquals(List.of("shown true", "paused false", "resumed true", "not available false", "confirmed true",
				"deadline passed false", "in time true", "taken down false", "reinstated true", "archived false"), found);
	}

	/** E07S4-D7: a resumption is a change of what the public sees, so the time moves to it. */
	@Test
	void get_resumedListing_lastChangedAtMoves() throws Exception {
		String listingId = liveListing().listingId();
		String code = publicCodeOf(listingId);
		Instant before = lastChangedAt(code);

		ok(pause(sale, listingId, pauseBody(versionOf(listingId), "OWNER_DEFERRAL", STOP_NOTE)));
		ok(resume(sale, listingId, resumptionBody(versionOf(listingId))));
		Instant after = lastChangedAt(code);

		assertTrue(after.isAfter(before), "before " + before + ", after " + after);
		assertEquals(jdbc.queryForObject("select resumed_at from listing_pauses where listing_id = ?",
				(row, n) -> row.getTimestamp(1).toInstant(), listingId), after);
	}

	/**
	 * 4.1: an {@code after} that is empty, in lower case, outside the code's letters, or given twice (two good codes
	 * included) answers 400 VALIDATION_FAILED with the one entry naming {@code after}, no value sent, and no-store.
	 */
	@Test
	void get_malformedAfter_validationFailedWithoutTheValue() throws Exception {
		List<String> expected = new ArrayList<>();
		List<String> answers = new ArrayList<>();
		for (String query : List.of("after=", "after=td-2345-6789", "after=TD-IOIO-2345", "after=TD-2345-678",
				"after=TD-2345-67890", "after=TD-2345-6789&after=TD-3456-789A")) {
			Result answer = feed("?" + query);
			String withoutCorrelation = answer.response().body()
					.replace(answer.body().path("correlationId").asString(), "");
			expected.add(query + " 400 VALIDATION_FAILED [{\"field\":\"after\",\"message\":\"This value is not"
					+ " accepted.\"}] no-store");
			answers.add(query + " " + answer.status() + " " + answer.body().path("code").asString() + " "
					+ answer.body().path("errors") + " " + answer.header("Cache-Control")
					+ (withoutCorrelation.toUpperCase(Locale.ROOT).contains("TD-") ? " echoes the value" : ""));
		}

		assertEquals(expected, answers);
	}

	/** 4.1: a query the container cannot read answers 400 MALFORMED_REQUEST, none of its text in the body. */
	@Test
	void get_unreadableQuery_malformedRequestWithoutTheValue() throws Exception {
		List<String> expected = new ArrayList<>();
		List<String> answers = new ArrayList<>();
		for (String query : List.of("after=%zz" + MARKER, "%zz" + MARKER + "=1", "after=" + MARKER + "%")) {
			Answer answer = RawHttp.send(port, "GET", FEED + "?" + query, List.of("X-Correlation-Id: corr-00000001"),
					null);
			JsonNode body = api.json().readTree(answer.body());
			expected.add(query + " 400 MALFORMED_REQUEST corr-00000001 no-store");
			answers.add(query + " " + answer.status() + " " + body.path("code").asString() + " "
					+ body.path("correlationId").asString() + " " + answer.header("Cache-Control")
					+ (answer.body().contains(MARKER) ? " echoes the query" : ""));
		}

		assertEquals(expected, answers);
	}

	/** 4.1, E07S4-D8: a shown listing published in a ward the catalog lacks: 500, no-store, no entry, no partial list. */
	@Test
	void get_wardOutsideTheCatalog_internalError() throws Exception {
		String shown = publicCodeOf(liveListing().listingId());
		String elsewhereId = liveListing().listingId();
		assertEquals(1, jdbc.update("update listing_publications set ward_code = '99999' where listing_id = ?",
				elsewhereId));

		Result answer = feed("");

		assertEquals("500 INTERNAL_ERROR no-store [code, correlationId, errors, message]", answer.status() + " "
				+ answer.body().path("code").asString() + " " + answer.header("Cache-Control") + " "
				+ sortedNames(answer.body()));
		assertFalse(answer.response().body().contains(shown), "a listing in the failed answer");
	}

	/** 4.1: HEAD answers 405 with Allow GET, no-store and no body to a signed-in caller, 401 to an anonymous one. */
	@Test
	void head_signedInAndAnonymous_methodNotAllowedAndUnauthorized() throws Exception {
		Result signedIn = head(sale);
		Result anonymous = head(null);

		assertEquals(List.of("405 GET no-store body 0", "401"), List.of(signedIn.status() + " " + signedIn.header("Allow")
				+ " " + signedIn.header("Cache-Control") + " body " + signedIn.response().body().length(),
				String.valueOf(anonymous.status())));
	}

	private Result feed(String query) throws Exception {
		return api.get(null, FEED + query);
	}

	private Result head(TestUser callerOrNull) throws Exception {
		return api.send(api.request(callerOrNull, FEED).method("HEAD", HttpRequest.BodyPublishers.noBody()).build());
	}

	private boolean inFeed(String code) throws Exception {
		Result answer = feed("");
		assertEquals(200, answer.status(), answer.rawBody());
		return !own(answer, Set.of(code)).isEmpty();
	}

	private Instant lastChangedAt(String code) throws Exception {
		Result answer = feed("");
		assertEquals(200, answer.status(), answer.rawBody());
		return Instant.parse(own(answer, Set.of(code)).getFirst().path("lastChangedAt").asString());
	}

	/** The entries of these codes, in the answer's order. */
	private static List<JsonNode> own(Result answer, Set<String> codes) {
		List<JsonNode> own = new ArrayList<>();
		answer.body().path("entries").forEach(entry -> {
			if (codes.contains(entry.path("code").asString())) {
				own.add(entry);
			}
		});
		return own;
	}

	private static List<String> codesOf(List<JsonNode> entries) {
		return entries.stream().map(entry -> entry.path("code").asString()).toList();
	}

	private static List<String> sortedNames(JsonNode node) {
		List<String> names = new ArrayList<>();
		node.properties().forEach(property -> names.add(property.getKey()));
		return names.stream().sorted().toList();
	}
}
