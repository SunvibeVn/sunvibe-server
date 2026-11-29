package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * The controls read over HTTP (listing-publish US-8 AC-1 to AC-4, BR-12, BR-17; E06-S8 spec section 4.5, E06S8-D2, D10,
 * D12; ST-14): the scope of the listing read for each role, the open records with their notes, the hints by state and
 * role, the reasons a viewer may not reinstate, an archived listing answering nothing more, and no user id. Needs
 * Docker.
 */
class ListingStopsReadApiPostgresTest extends ListingStopApiTestBase {

	@Override
	String phonePrefix() {
		return "0875";
	}

	/** ST-14: the assigned Sale and the four every-listing roles read it; a SALE who is not the assignee the one 404. */
	@Test
	void stops_eachRole_scopeAndAnswer() throws Exception {
		String listingId = liveListing().listingId();
		long version = versionOf(listingId);

		Result assignee = stops(sale, listingId);
		assertEquals(200, assignee.status(), assignee.rawBody());
		assertCode(404, "NOT_FOUND", stops(otherSale, listingId));
		for (TestUser caller : List.of(sale, leader, manager, admin, reviewer)) {
			Result answer = stops(caller, listingId);
			assertEquals(200, answer.status(), answer.rawBody());
			assertEquals(List.of(listingId, "PUBLISHED", String.valueOf(version)), List.of(
					answer.body().path("listingId").asString(), answer.body().path("state").asString(),
					answer.body().path("dataVersion").asString()), caller.userId());
		}
	}

	/** E06S8-D10: [pause, resume, take down, reinstate] by state and role, with the open records. */
	@Test
	void stops_openRecordsAndHints_byStateAndRole() throws Exception {
		String unpublished = listingInEffect().listingId();
		assertEquals(List.of(false, false, true, false), hints(ok(stops(sale, unpublished))), "Unpublished, the Sale");

		String published = liveListing().listingId();
		assertEquals(List.of(true, false, true, false), hints(ok(stops(sale, published))), "Published, the Sale");
		assertEquals(List.of(false, false, true, false), hints(ok(stops(reviewer, published))), "Published, a reviewer");

		String paused = paused().listingId();
		JsonNode pausedAnswer = ok(stops(manager, paused)).body();
		assertEquals(List.of(false, true, true, false), hints(pausedAnswer), "Paused, a manager");
		assertEquals(List.of(false, false, true, false), hints(ok(stops(reviewer, paused))), "Paused, a reviewer");
		assertEquals(List.of("OWNER_DEFERRAL", STOP_NOTE), List.of(pausedAnswer.path("pause").path("reasonGroup")
				.asString(), pausedAnswer.path("pause").path("note").asString()));
		assertTrue(pausedAnswer.path("takedown").isNull(), pausedAnswer.toString());

		String takenDown = takenDownFrom("PAUSED").listingId();
		JsonNode takenDownAnswer = ok(stops(reviewer, takenDown)).body();
		assertEquals(List.of(false, false, false, true), hints(takenDownAnswer), "Urgently unpublished, a reviewer");
		assertAll(
				() -> assertEquals("URGENTLY_UNPUBLISHED", takenDownAnswer.path("state").asString()),
				() -> assertEquals(STOP_NOTE, takenDownAnswer.path("pause").path("note").asString()),
				() -> assertEquals(List.of("COMPLAINT", TAKEDOWN_NOTE, "PAUSED"), List.of(
						takenDownAnswer.path("takedown").path("reasonGroup").asString(),
						takenDownAnswer.path("takedown").path("note").asString(),
						takenDownAnswer.path("takedown").path("stateBefore").asString())),
				() -> assertFalse(takenDownAnswer.path("takedown").path("takenDownAt").asString().isEmpty()),
				() -> assertEquals(1, takenDownAnswer.path("liveRevisionNo").asInt()),
				() -> assertTrue(takenDownAnswer.path("approvedRevisionNo").isNull()));
	}

	/** E06S8-D12: the Sale's three reasons, an author reviewer's AUTHOR, an eligible reviewer none and may reinstate. */
	@Test
	void stops_reinstateReasons_saleAuthorEligible() throws Exception {
		TestUser author = survey.user("Stops Live Author", "LISTING_REVIEWER");
		String listingId = takenDownFrom("PUBLISHED").listingId();
		liveAuthor(listingId, 1, author);

		JsonNode saleAnswer = ok(stops(sale, listingId)).body();
		assertFalse(saleAnswer.path("viewerMayReinstate").asBoolean(), saleAnswer.toString());
		assertEquals(List.of("NOT_A_REVIEWER", "AUTHOR", "ASSIGNED_SALE"), reinstateReasons(saleAnswer));
		assertEquals(List.of("AUTHOR"), reinstateReasons(ok(stops(author, listingId)).body()));
		JsonNode eligible = ok(stops(reviewer, listingId)).body();
		assertEquals(List.of(), reinstateReasons(eligible));
		assertTrue(eligible.path("viewerMayReinstate").asBoolean(), eligible.toString());
	}

	/** ST-14: archived, because the agreement ended and stored: no record, no number, every hint false, no reason. */
	@Test
	void stops_archivedStoredOrEnded_noRecordHintsFalse() throws Exception {
		Drafting ended = paused();
		terminated(ended);

		JsonNode endedAnswer = ok(stops(manager, ended.listingId())).body();
		assertEquals("ARCHIVED", endedAnswer.path("state").asString());
		assertTrue(endedAnswer.path("pause").isNull(), endedAnswer.toString());
		assertArchivedView(endedAnswer);

		String stored = takenDownFrom("PUBLISHED").listingId();
		archivedBySql(stored);
		JsonNode storedAnswer = ok(stops(reviewer, stored)).body();
		assertEquals("ARCHIVED", storedAnswer.path("state").asString());
		assertArchivedView(storedAnswer);
	}

	/** E06S8-D10, E06S4-D15: no user id of the fixture anywhere in the body. */
	@Test
	void stops_body_noUserId() throws Exception {
		String listingId = takenDownFrom("PAUSED").listingId();

		Result answer = ok(stops(manager, listingId));

		for (TestUser user : List.of(sale, manager, reviewer, admin)) {
			assertFalse(answer.rawBody().contains(user.userId()), answer.rawBody());
		}
	}

	@Test
	void stops_customerUnknownNoToken_forbiddenNotFoundUnauthorized() throws Exception {
		String listingId = liveListing().listingId();

		assertCode(403, "FORBIDDEN", stops(customer, listingId));
		assertCode(404, "NOT_FOUND", stops(reviewer, UNKNOWN));
		assertCode(404, "NOT_FOUND", stops(reviewer, "not-an-id"));
		assertCode(401, "UNAUTHORIZED", stops(null, listingId));
	}

	private static void assertArchivedView(JsonNode answer) {
		assertAll(
				() -> assertTrue(answer.path("pause").isNull(), answer.toString()),
				() -> assertTrue(answer.path("takedown").isNull(), answer.toString()),
				() -> assertTrue(answer.path("liveRevisionNo").isNull(), answer.toString()),
				() -> assertTrue(answer.path("approvedRevisionNo").isNull(), answer.toString()),
				() -> assertEquals(List.of(false, false, false, false), hints(answer)),
				() -> assertEquals(List.of(), reinstateReasons(answer)));
	}

	private static List<Boolean> hints(Result answer) {
		return hints(answer.body());
	}

	private static List<Boolean> hints(JsonNode body) {
		return List.of(body.path("viewerMayPause").asBoolean(), body.path("viewerMayResume").asBoolean(),
				body.path("viewerMayTakeDown").asBoolean(), body.path("viewerMayReinstate").asBoolean());
	}

	private static List<String> reinstateReasons(JsonNode body) {
		List<String> reasons = new ArrayList<>();
		body.path("reinstateNotEligibleReasons").forEach(reason -> reasons.add(reason.asString()));
		return reasons;
	}
}
