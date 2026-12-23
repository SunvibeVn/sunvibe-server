package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * A listing's history over HTTP (listing-publish US-10 AC-1, US-9 AC-3, listing BR-5; E06-S16a spec 4.2, 4.3,
 * E06S16a-D6 to D8; ST-7): the role gate and the one 404; a malformed cursor; the rows a create, a save, an urgent
 * unpublish and an archive write, with the names each viewer reads; another listing's row or an unknown id as the cursor;
 * rows of the system and of an unknown account; two pages. Rows written by SQL carry JVM times after the chain's rows
 * (testing.md). Needs Docker.
 */
class ListingHistoryApiPostgresTest extends ListingArchiveApiTestBase {

	@Override
	String phonePrefix() {
		return "0895";
	}

	/** D6: 401, 403 for a CUSTOMER, and the one 404 for a malformed id, an unknown id and another SALE. */
	@Test
	void getListingHistory_accessAnswers_oneNotFound() throws Exception {
		String listingId = liveListing().listingId();

		assertAll(
				() -> assertCode(401, "UNAUTHORIZED", history(null, listingId, "")),
				() -> assertCode(403, "FORBIDDEN", history(customer, listingId, "")),
				() -> assertCode(404, "NOT_FOUND", history(sale, "not-an-id", "")),
				() -> assertCode(404, "NOT_FOUND", history(sale, UNKNOWN, "")),
				() -> assertCode(404, "NOT_FOUND", history(otherSale, listingId, "")),
				() -> assertEquals(history(sale, UNKNOWN, "").body().path("message"),
						history(otherSale, listingId, "").body().path("message")));
	}

	@Test
	void getListingHistory_malformedCursor_validationFailed() throws Exception {
		String listingId = liveListing().listingId();

		Result answer = history(sale, listingId, "?cursor=abc");

		assertCode(400, "VALIDATION_FAILED", answer);
		assertEquals("cursor", answer.body().path("errors").get(0).path("field").asString(), answer.rawBody());
		assertFalse(answer.rawBody().contains("abc"), answer.rawBody());
	}

	/**
	 * D7, D8: after create and save, a manager's urgent unpublish and the SALE's archive, the SALE reads the archive's two
	 * rows, then the urgent unpublish unnamed, then the earlier rows; the manager and the reviewer read the same rows and
	 * times, with the manager named on the urgent unpublish. No body holds a user id, a reason or a note.
	 */
	@Test
	void getListingHistory_createSaveTakedownArchive_rowsNamesPerViewer() throws Exception {
		String listingId = listingInEffect().listingId();
		ok(saveContent(sale, listingId, "1", completeContentBody(versionOf(listingId))));
		String saleName = displayNameOf(sale);
		String managerName = displayNameOf(manager);

		List<String> afterSave = rows(ok(history(sale, listingId, "")).body());
		assertEquals(List.of("REVISION_SAVED 1 STAFF " + saleName, "CREATED 1 STAFF " + saleName), afterSave);

		ok(takeDown(manager, listingId, takedownBody(versionOf(listingId), "COMPLAINT", TAKEDOWN_NOTE)));
		ok(archive(sale, listingId, archiveBody(versionOf(listingId), "OTHER", null)));

		Result bySale = ok(history(sale, listingId, ""));
		List<String> saleRows = rows(bySale.body());
		assertAll(
				() -> assertEquals(5, saleRows.size(), saleRows.toString()),
				() -> assertEquals(Set.of("LISTING_ARCHIVED - STAFF " + saleName,
						"REVISION_CANCELLED_ON_ARCHIVE 1 STAFF " + saleName), Set.copyOf(saleRows.subList(0, 2))),
				() -> assertEquals(List.of("LISTING_TAKEN_DOWN - STAFF -", "REVISION_SAVED 1 STAFF " + saleName,
						"CREATED 1 STAFF " + saleName), saleRows.subList(2, 5)));

		List<String> named = new ArrayList<>(saleRows);
		named.set(2, "LISTING_TAKEN_DOWN - STAFF " + managerName);
		List<String> saleTimes = times(bySale.body());
		List<Result> answers = new ArrayList<>(List.of(bySale));
		for (TestUser reader : List.of(manager, reviewer)) {
			Result answer = ok(history(reader, listingId, ""));
			answers.add(answer);
			List<String> readerRows = rows(answer.body());
			assertAll(
					() -> assertEquals(Set.copyOf(named.subList(0, 2)), Set.copyOf(readerRows.subList(0, 2)),
							reader.userId()),
					() -> assertEquals(named.subList(2, 5), readerRows.subList(2, 5), reader.userId()),
					() -> assertEquals(saleTimes, times(answer.body()), reader.userId()));
		}
		for (Result answer : answers) {
			for (String hidden : List.of(sale.userId(), manager.userId(), reviewer.userId(), "COMPLAINT", TAKEDOWN_NOTE,
					"\"OTHER\"")) {
				assertFalse(answer.rawBody().contains(hidden), hidden + " in " + answer.rawBody());
			}
		}
	}

	/** D6: another listing's row and an unknown id as the cursor: the same empty page, no 400. */
	@Test
	void getListingHistory_foreignOrUnknownCursor_emptyPage() throws Exception {
		String listingId = liveListing().listingId();
		String otherListing = listingInEffect().listingId();
		String foreignRow = ids.generateId();
		jdbc.update("insert into listing_history (id, listing_id, action, revision_no, actor_user_id, occurred_at)"
				+ " values (?, ?, 'REVISION_SAVED', 1, ?, ?)", foreignRow, otherListing, sale.userId(),
				Timestamp.from(Instant.now().plusSeconds(1).truncatedTo(ChronoUnit.MICROS)));

		Result foreign = ok(history(sale, listingId, "?cursor=" + foreignRow));
		Result unknown = ok(history(sale, listingId, "?cursor=" + UNKNOWN));

		assertAll(
				() -> assertEquals("[]", foreign.body().path("items").toString()),
				() -> assertFalse(foreign.body().path("hasMore").asBoolean()),
				() -> assertTrue(foreign.body().path("nextCursor").isNull(), foreign.rawBody()),
				() -> assertEquals(foreign.body(), unknown.body()));
	}

	/** D7: a row without an actor reads SYSTEM, an actor without an account STAFF unnamed; Archived still answers. */
	@Test
	void getListingHistory_sqlRows_systemUnknownActorArchivedState() throws Exception {
		String listingId = liveListing().listingId();
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		insertRow(listingId, "LISTING_ARCHIVED", null, null, now.plusSeconds(1));
		insertRow(listingId, "REVISION_SAVED", 1, ids.generateId(), now.plusSeconds(2));
		archivedBySql(listingId);

		JsonNode items = ok(history(manager, listingId, "")).body().path("items");

		assertAll(
				() -> assertEquals(Arrays.asList("REVISION_SAVED", 1, "STAFF", null),
						fields(items.get(0))),
				() -> assertEquals(now.plusSeconds(2), Instant.parse(items.get(0).path("occurredAt").asString())),
				() -> assertEquals(Arrays.asList("LISTING_ARCHIVED", null, "SYSTEM", null), fields(items.get(1))),
				() -> assertEquals(now.plusSeconds(1), Instant.parse(items.get(1).path("occurredAt").asString())));
	}

	/** D6: 52 rows: 50, more and a cursor; the next page the last 2; together every row once, newest first. */
	@Test
	void getListingHistory_fiftyTwoRows_twoPages() throws Exception {
		String listingId = listingInEffect().listingId();
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		int written = history(listingId).size();
		for (int number = 1; number <= 52 - written; number++) {
			insertRow(listingId, "REVISION_SAVED", 1, sale.userId(), now.plusSeconds(number));
		}

		JsonNode first = ok(history(sale, listingId, "")).body();
		JsonNode next = ok(history(sale, listingId, "?cursor=" + first.path("nextCursor").asString())).body();

		List<String> both = new ArrayList<>(times(first));
		both.addAll(times(next));
		List<String> stored = jdbc.queryForList("select occurred_at from listing_history where listing_id = ?"
				+ " order by occurred_at desc, id desc", Timestamp.class, listingId).stream()
				.map(at -> at.toInstant().toString()).toList();
		assertAll(
				() -> assertEquals(50, first.path("items").size()),
				() -> assertTrue(first.path("hasMore").asBoolean()),
				() -> assertTrue(first.path("nextCursor").asString().matches("^[0-9A-Z]{26}$"), first.toString()),
				() -> assertEquals(2, next.path("items").size()),
				() -> assertFalse(next.path("hasMore").asBoolean()),
				() -> assertTrue(next.path("nextCursor").isNull(), next.toString()),
				() -> assertEquals(52, stored.size()),
				() -> assertEquals(stored, both));
	}

	// ==================== helpers ====================

	private Result history(TestUser caller, String listingId, String query) throws Exception {
		return api.get(caller, LISTINGS + "/" + listingId + "/history" + query);
	}

	private void insertRow(String listingId, String action, Integer revisionNo, String actorOrNull, Instant at) {
		jdbc.update("insert into listing_history (id, listing_id, action, revision_no, actor_user_id, occurred_at)"
				+ " values (?, ?, ?, ?, ?, ?)", ids.generateId(), listingId, action, revisionNo, actorOrNull,
				Timestamp.from(at));
	}

	/** Each row as "action revision actorType actorName", a null as "-". */
	private static List<String> rows(JsonNode answer) {
		List<String> rows = new ArrayList<>();
		answer.path("items").forEach(item -> rows.add(item.path("action").asString() + " "
				+ (item.path("revisionNo").isNull() ? "-" : item.path("revisionNo").asInt()) + " "
				+ item.path("actorType").asString() + " "
				+ (item.path("actorName").isNull() ? "-" : item.path("actorName").asString())));
		return rows;
	}

	/** Each row's time as an instant's text, in the answer's order. */
	private static List<String> times(JsonNode answer) {
		List<String> times = new ArrayList<>();
		answer.path("items").forEach(item -> times.add(Instant.parse(item.path("occurredAt").asString()).toString()));
		return times;
	}

	/** action, revisionNo, actorType, actorName; a JSON null as null. */
	private static List<Object> fields(JsonNode item) {
		List<String> names = new ArrayList<>();
		item.properties().forEach(entry -> names.add(entry.getKey()));
		assertEquals(List.of("action", "actorName", "actorType", "occurredAt", "revisionNo"),
				names.stream().sorted().toList(), item.toString());
		return Arrays.asList(item.path("action").asString(),
				item.path("revisionNo").isNull() ? null : item.path("revisionNo").asInt(),
				item.path("actorType").asString(),
				item.path("actorName").isNull() ? null : item.path("actorName").asString());
	}
}
