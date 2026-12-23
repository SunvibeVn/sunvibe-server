package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * The pause over HTTP (listing-publish US-8 AC-1, AC-5, BR-12, BR-13; E06-S8 spec section 4.1, E06S8-D2, D3, D5; ST-1,
 * ST-2, ST-8 paused half, ST-24; Review Focus 1 and 4): the assigned Sale, a SALE_LEADER, a SALES_MANAGER and an ADMIN
 * pause a Published listing, which leaves the public read from the commit with its record, history row and one event;
 * every refusal answers its code and writes nothing; a paused listing puts nothing live. Needs Docker.
 */
class ListingPauseApiPostgresTest extends ListingStopApiTestBase {

	private static final String SMILE = new String(Character.toChars(0x1F600));

	@Override
	String phonePrefix() {
		return "0871";
	}

	/** ST-1: one listing per caller; each paused, recorded, its row deleted, its history and its one event. */
	@Test
	void pause_assignedSaleLeaderManagerAdmin_pausedRecordedHidden() throws Exception {
		for (TestUser caller : List.of(sale, leader, manager, admin)) {
			String listingId = liveListing().listingId();
			String code = publicCodeOf(listingId);
			assertEquals(200, publicRead(code).status(), "visible before the pause");
			long version = versionOf(listingId);
			clearListingEventRows(listingId);

			Result answer = pause(caller, listingId, pauseBody(version, "CONTENT_EDIT", STOP_NOTE));

			assertEquals(200, answer.status(), answer.rawBody());
			assertEquals("PAUSED", answer.body().path("state").asString(), answer.rawBody());
			assertEquals(version + 1, answer.body().path("dataVersion").asLong(), answer.rawBody());
			assertTrue(answer.body().path("wentLiveRevisionNo").isNull(), answer.rawBody());
			assertEquals(version + 1, versionOf(listingId));
			Map<String, Object> pause = openPause(listingId);
			assertNotNull(pause, caller.userId());
			assertEquals(List.of("CONTENT_EDIT", STOP_NOTE, caller.userId()), List.of(pause.get("reason_group"),
					pause.get("note"), pause.get("paused_by")));
			assertNotNull(pause.get("paused_at"));
			assertEquals(0, publicationRows(listingId), "the live row deleted");
			assertEquals("LISTING_PAUSED - " + caller.userId(), history(listingId).getLast());
			assertEquals(List.of(eventRow(listingId)), listingEventRows(listingId));
			assertEquals("PAUSED", state(listingId));
			assertCode(404, "NOT_FOUND", publicRead(code));
		}
	}

	/** ST-2: from Unpublished, Paused and Urgently unpublished: 409 LISTING_STATE_CONFLICT, nothing written. */
	@Test
	void pause_notPublished_stateConflictNothingWritten() throws Exception {
		for (String listingId : List.of(listingInEffect().listingId(), paused().listingId(),
				takenDownFrom("PUBLISHED").listingId())) {
			StopRows before = stopRows(listingId);

			Result answer = pause(manager, listingId, pauseBody(versionOf(listingId), "OTHER", STOP_NOTE));

			assertCode(409, "LISTING_STATE_CONFLICT", answer);
			assertEquals("The command does not apply to the listing's state.", answer.body().path("message").asString());
			assertEquals(0, answer.body().path("errors").size(), answer.rawBody());
			assertNothingWritten(before, listingId);
		}
	}

	/** ST-2: archived, stored and because the agreement ended: 409 LISTING_ARCHIVED, nothing written. */
	@Test
	void pause_archivedStoredOrEnded_archivedNothingWritten() throws Exception {
		String stored = liveListing().listingId();
		archivedBySql(stored);
		StopRows storedBefore = stopRows(stored);

		assertCode(409, "LISTING_ARCHIVED", pause(sale, stored, pauseBody(versionOf(stored), "OTHER", STOP_NOTE)));
		assertNothingWritten(storedBefore, stored);

		Drafting ended = liveListing();
		terminated(ended);
		StopRows endedBefore = stopRows(ended.listingId());
		assertCode(409, "LISTING_ARCHIVED", pause(sale, ended.listingId(), pauseBody(versionOf(ended.listingId()), "OTHER",
				STOP_NOTE)));
		assertNothingWritten(endedBefore, ended.listingId());
	}

	/** ST-2, listing BR-3: a stale data version: 409 CONCURRENT_MODIFICATION, nothing written. */
	@Test
	void pause_staleVersion_concurrentNothingWritten() throws Exception {
		String listingId = liveListing().listingId();
		StopRows before = stopRows(listingId);

		assertCode(409, "CONCURRENT_MODIFICATION", pause(sale, listingId, pauseBody(versionOf(listingId) - 1, "OTHER",
				STOP_NOTE)));
		assertNothingWritten(before, listingId);
	}

	/** ST-2, E06S8-D5 steps 2, 3: LISTING_REVIEWER and CUSTOMER 403, also with a malformed id; nothing written. */
	@Test
	void pause_reviewerOrCustomer_forbiddenAlsoMalformedId() throws Exception {
		String listingId = liveListing().listingId();
		StopRows before = stopRows(listingId);
		Map<String, Object> body = pauseBody(versionOf(listingId), "OTHER", STOP_NOTE);

		assertCode(403, "FORBIDDEN", pause(reviewer, listingId, body));
		assertCode(403, "FORBIDDEN", pause(customer, listingId, body));
		assertCode(403, "FORBIDDEN", pause(reviewer, "not-an-id", body));
		assertCode(403, "FORBIDDEN", pause(customer, "not-an-id", body));
		assertNothingWritten(before, listingId);
	}

	/** ST-2, listing BR-5: a SALE who is not the assignee, an unknown and a malformed id: the one 404 body. */
	@Test
	void pause_otherSaleUnknownOrMalformedId_oneNotFound() throws Exception {
		String listingId = liveListing().listingId();
		StopRows before = stopRows(listingId);
		Map<String, Object> body = pauseBody(versionOf(listingId), "OTHER", STOP_NOTE);

		Result otherSaleAnswer = pause(otherSale, listingId, body);
		Result unknownAnswer = pause(sale, UNKNOWN, body);
		Result malformedAnswer = pause(sale, "not-an-id", body);

		assertCode(404, "NOT_FOUND", otherSaleAnswer);
		assertEquals(bodyWithoutCorrelation(otherSaleAnswer), bodyWithoutCorrelation(unknownAnswer));
		assertEquals(bodyWithoutCorrelation(otherSaleAnswer), bodyWithoutCorrelation(malformedAnswer));
		assertNothingWritten(before, listingId);
	}

	@Test
	void pause_noToken_unauthorized() throws Exception {
		String listingId = liveListing().listingId();
		StopRows before = stopRows(listingId);

		assertCode(401, "UNAUTHORIZED", pause(null, listingId, pauseBody(versionOf(listingId), "OTHER", STOP_NOTE)));
		assertNothingWritten(before, listingId);
	}

	/** ST-2: the group and the note checked at the edge, each its one entry; nothing written. */
	@Test
	void pause_badGroupOrNote_validationEntries() throws Exception {
		String listingId = liveListing().listingId();
		StopRows before = stopRows(listingId);
		long version = versionOf(listingId);

		assertValidation(pause(sale, listingId, pauseBody(version, null, STOP_NOTE)), "reasonGroup", null);
		assertValidation(pause(sale, listingId, pauseBody(version, "COMPLAINT", STOP_NOTE)), "reasonGroup", null);
		assertValidation(pause(sale, listingId, pauseBody(version, "OTHER", "   ")), "note", null);
		assertValidation(pause(sale, listingId, pauseBody(version, "OTHER", null)), "note", null);
		assertValidation(pause(sale, listingId, pauseBody(version, "OTHER", SMILE.repeat(1001))), "note", null);
		assertValidation(pause(sale, listingId, pauseBody(version, "OTHER", "Ghi \u0007 chú")), "note", null);
		assertNothingWritten(before, listingId);
	}

	/** E06S8-P5: a note of no-break or ideographic spaces normalizes to none: 400 with the one entry note. */
	@Test
	void pause_noteOfUnicodeSpacesOnly_validationNote() throws Exception {
		String listingId = liveListing().listingId();
		StopRows before = stopRows(listingId);

		assertValidation(pause(sale, listingId, pauseBody(versionOf(listingId), "OTHER", "\u00A0")), "note", null);
		assertValidation(pause(sale, listingId, pauseBody(versionOf(listingId), "OTHER", "\u3000 ")), "note", null);
		assertNothingWritten(before, listingId);
	}

	/** ST-24: dataVersion missing, negative, unreadable; a numeric string read as the number. */
	@Test
	void pause_dataVersionShapes_validationOrMalformed() throws Exception {
		String listingId = liveListing().listingId();
		StopRows before = stopRows(listingId);
		String path = LISTINGS + "/" + listingId + "/pause";

		assertValidation(pause(sale, listingId, pauseBody(null, "OTHER", STOP_NOTE)), "dataVersion", null);
		assertValidation(pause(sale, listingId, pauseBody(-1L, "OTHER", STOP_NOTE)), "dataVersion", null);
		assertMalformed(postRaw(sale, path, "not json"));
		assertMalformed(postRaw(sale, path, "{\"dataVersion\":\"x\",\"reasonGroup\":\"OTHER\",\"note\":\"Ghi chú\"}"));
		assertMalformed(postRaw(sale, path, "{\"dataVersion\":{},\"reasonGroup\":\"OTHER\",\"note\":\"Ghi chú\"}"));
		assertNothingWritten(before, listingId);

		Result coerced = pause(sale, listingId, pauseBody(String.valueOf(versionOf(listingId)), "OTHER", STOP_NOTE));

		assertEquals(200, coerced.status(), coerced.rawBody());
		assertEquals("PAUSED", state(listingId));
	}

	/** Review Focus 1: CR LF and spaces around: stored normalized, and the controls read answers the stored form. */
	@Test
	void pause_noteCrlfAndSpaces_storedNormalized() throws Exception {
		String listingId = liveListing().listingId();

		ok(pause(sale, listingId, pauseBody(versionOf(listingId), "OTHER", "  a\r\nb ")));

		assertEquals("a\nb", openPause(listingId).get("note"));
		assertEquals("a\nb", ok(stops(manager, listingId)).body().path("pause").path("note").asString());
	}

	/** Review Focus 4: 1,000 astral code points (2,000 UTF-16 units) are a storable note. */
	@Test
	void pause_thousandAstralCodePoints_stored() throws Exception {
		String listingId = liveListing().listingId();
		String note = SMILE.repeat(1000);

		Result answer = pause(sale, listingId, pauseBody(versionOf(listingId), "OTHER", note));

		assertEquals(200, answer.status(), answer.rawBody());
		assertEquals(note, openPause(listingId).get("note"));
	}

	/**
	 * ST-8 (paused half), listing-publish BR-12: while Paused the Sale's put live is refused with reasons.LISTING_STATE, a
	 * valid confirmation puts nothing live, and a new revision is still started, submitted and approved, nothing live.
	 */
	@Test
	void paused_putLiveApprovalRecord_nothingGoesLive() throws Exception {
		Drafting drafting = liveWithWaiting();
		String listingId = drafting.listingId();
		ok(pause(sale, listingId, pauseBody(versionOf(listingId), "CONTENT_EDIT", STOP_NOTE)));

		Result putLive = putLive(sale, listingId, "2", versionOf(listingId));

		assertCode(409, "PUT_LIVE_REFUSED", putLive);
		assertTrue(fields(putLive).contains("reasons.LISTING_STATE"), putLive.rawBody());
		Result recorded = recordFreshness(sale, listingId, validRecord(versionOf(listingId)));
		assertEquals(201, recorded.status(), recorded.rawBody());
		assertEquals("APPROVED", revisionStatus(listingId, 2));
		assertEquals(201, startRevision(sale, listingId, versionOf(listingId)).status());
		ok(saveContent(sale, listingId, "3", completeContentBody(versionOf(listingId))));
		ok(captureTerms(sale, listingId, "3", versionOf(listingId), "IN_EFFECT"));
		ok(submit(sale, listingId, "3", versionOf(listingId)));
		decided(reviewer, listingId, "3", approval(versionOf(listingId)));
		assertEquals(List.of("LIVE", "CANCELLED", "APPROVED"), List.of(revisionStatus(listingId, 1),
				revisionStatus(listingId, 2), revisionStatus(listingId, 3)));
		assertEquals("PAUSED", state(listingId));
		assertEquals(0, publicationRows(listingId));
		assertNull(openTakedown(listingId));
		assertNotNull((Timestamp) openPause(listingId).get("paused_at"));
	}
}
