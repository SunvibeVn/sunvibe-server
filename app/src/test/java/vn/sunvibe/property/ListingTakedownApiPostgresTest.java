package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * The urgent unpublish over HTTP (listing-publish US-8 AC-3, AC-5, BR-12, BR-13; E06-S8 spec section 4.3, E06S8-D2, D3,
 * D5, D13; ST-6, ST-7, ST-8, ST-24; Review Focus 2): the assigned Sale, a manager or a listing reviewer urgently
 * unpublishes an Unpublished, Published or Paused listing at once, its record keeping the state it left, an open pause
 * left open; every refusal answers its code and writes nothing; nothing goes live meanwhile. Needs Docker.
 */
class ListingTakedownApiPostgresTest extends ListingStopApiTestBase {

	private static final String SMILE = new String(Character.toChars(0x1F600));

	@Override
	String phonePrefix() {
		return "0873";
	}

	/** ST-6: from Unpublished by the Sale, from Published by a manager, from Paused by a reviewer. */
	@Test
	void takeDown_fromEachState_recordKeepsStateBeforeHidden() throws Exception {
		Map<String, TestUser> callers = new java.util.LinkedHashMap<>();
		callers.put("UNPUBLISHED", sale);
		callers.put("PUBLISHED", manager);
		callers.put("PAUSED", reviewer);
		for (Map.Entry<String, TestUser> entry : callers.entrySet()) {
			String from = entry.getKey();
			TestUser caller = entry.getValue();
			String listingId = switch (from) {
				case "UNPUBLISHED" -> listingInEffect().listingId();
				case "PUBLISHED" -> liveListing().listingId();
				default -> paused().listingId();
			};
			long version = versionOf(listingId);
			clearListingEventRows(listingId);

			Result answer = takeDown(caller, listingId, takedownBody(version, "SUSPECTED_FRAUD", TAKEDOWN_NOTE));

			assertEquals(200, answer.status(), answer.rawBody());
			assertEquals("URGENTLY_UNPUBLISHED", answer.body().path("state").asString(), answer.rawBody());
			assertEquals(version + 1, answer.body().path("dataVersion").asLong(), answer.rawBody());
			Map<String, Object> takedown = openTakedown(listingId);
			assertNotNull(takedown, from);
			assertEquals(List.of(from, "SUSPECTED_FRAUD", TAKEDOWN_NOTE, caller.userId()),
					List.of(takedown.get("state_before"), takedown.get("reason_group"), takedown.get("note"),
							takedown.get("taken_down_by")), from);
			assertEquals("PAUSED".equals(from), openPause(listingId) != null, from + ": an open pause stays open");
			assertEquals(0, publicationRows(listingId), from);
			assertEquals("LISTING_TAKEN_DOWN - " + caller.userId(), history(listingId).getLast());
			assertEquals(List.of(eventRow(listingId)), listingEventRows(listingId));
			assertCode(404, "NOT_FOUND", publicRead(publicCodeOf(listingId)));
		}
	}

	/** Review Focus 2: an agreement E05 suspended (not ended) never delays a safety stop: it takes effect at once. */
	@Test
	void takeDown_agreementSuspended_takesEffect() throws Exception {
		Drafting drafting = liveListing();
		suspended(manager, drafting.chain().agreementId());
		String listingId = drafting.listingId();

		Result answer = takeDown(sale, listingId, takedownBody(versionOf(listingId), "COMPLAINT", TAKEDOWN_NOTE));

		assertEquals(200, answer.status(), answer.rawBody());
		assertEquals("URGENTLY_UNPUBLISHED", state(listingId));
	}

	/** ST-7: already Urgently unpublished: 409 LISTING_STATE_CONFLICT, nothing written. */
	@Test
	void takeDown_alreadyUrgentlyUnpublished_stateConflict() throws Exception {
		String listingId = takenDownFrom("PUBLISHED").listingId();
		StopRows before = stopRows(listingId);

		assertCode(409, "LISTING_STATE_CONFLICT", takeDown(manager, listingId, takedownBody(versionOf(listingId),
				"COMPLAINT", TAKEDOWN_NOTE)));
		assertNothingWritten(before, listingId);
	}

	@Test
	void takeDown_archivedStoredOrEnded_archived() throws Exception {
		String stored = liveListing().listingId();
		archivedBySql(stored);
		StopRows storedBefore = stopRows(stored);

		assertCode(409, "LISTING_ARCHIVED", takeDown(sale, stored, takedownBody(versionOf(stored), "COMPLAINT",
				TAKEDOWN_NOTE)));
		assertNothingWritten(storedBefore, stored);

		Drafting ended = liveListing();
		terminated(ended);
		StopRows endedBefore = stopRows(ended.listingId());
		assertCode(409, "LISTING_ARCHIVED", takeDown(reviewer, ended.listingId(),
				takedownBody(versionOf(ended.listingId()), "COMPLAINT", TAKEDOWN_NOTE)));
		assertNothingWritten(endedBefore, ended.listingId());
	}

	@Test
	void takeDown_staleVersion_concurrent() throws Exception {
		String listingId = liveListing().listingId();
		StopRows before = stopRows(listingId);

		assertCode(409, "CONCURRENT_MODIFICATION", takeDown(sale, listingId, takedownBody(versionOf(listingId) - 1,
				"COMPLAINT", TAKEDOWN_NOTE)));
		assertNothingWritten(before, listingId);
	}

	@Test
	void takeDown_customer_forbiddenAlsoMalformedId() throws Exception {
		String listingId = liveListing().listingId();
		StopRows before = stopRows(listingId);
		Map<String, Object> body = takedownBody(versionOf(listingId), "COMPLAINT", TAKEDOWN_NOTE);

		assertCode(403, "FORBIDDEN", takeDown(customer, listingId, body));
		assertCode(403, "FORBIDDEN", takeDown(customer, "not-an-id", body));
		assertNothingWritten(before, listingId);
	}

	@Test
	void takeDown_otherSaleOrUnknownId_oneNotFound() throws Exception {
		String listingId = liveListing().listingId();
		StopRows before = stopRows(listingId);
		Map<String, Object> body = takedownBody(versionOf(listingId), "COMPLAINT", TAKEDOWN_NOTE);

		Result otherSaleAnswer = takeDown(otherSale, listingId, body);
		Result unknownAnswer = takeDown(reviewer, UNKNOWN, body);

		assertCode(404, "NOT_FOUND", otherSaleAnswer);
		assertEquals(bodyWithoutCorrelation(otherSaleAnswer), bodyWithoutCorrelation(unknownAnswer));
		assertNothingWritten(before, listingId);
	}

	@Test
	void takeDown_noToken_unauthorized() throws Exception {
		String listingId = liveListing().listingId();
		StopRows before = stopRows(listingId);

		assertCode(401, "UNAUTHORIZED", takeDown(null, listingId, takedownBody(versionOf(listingId), "COMPLAINT",
				TAKEDOWN_NOTE)));
		assertNothingWritten(before, listingId);
	}

	@Test
	void takeDown_badGroupOrNote_validationEntries() throws Exception {
		String listingId = liveListing().listingId();
		StopRows before = stopRows(listingId);
		long version = versionOf(listingId);

		assertValidation(takeDown(sale, listingId, takedownBody(version, null, TAKEDOWN_NOTE)), "reasonGroup", null);
		assertValidation(takeDown(sale, listingId, takedownBody(version, "OTHER", TAKEDOWN_NOTE)), "reasonGroup", null);
		assertValidation(takeDown(sale, listingId, takedownBody(version, "COMPLAINT", "   ")), "note", null);
		assertValidation(takeDown(sale, listingId, takedownBody(version, "COMPLAINT", SMILE.repeat(1001))), "note",
				null);
		assertValidation(takeDown(sale, listingId, takedownBody(version, "COMPLAINT", "Ghi \u0007 chú")), "note", null);
		assertNothingWritten(before, listingId);
	}

	@Test
	void takeDown_noteOfUnicodeSpacesOnly_validationNote() throws Exception {
		String listingId = liveListing().listingId();
		StopRows before = stopRows(listingId);

		assertValidation(takeDown(sale, listingId, takedownBody(versionOf(listingId), "COMPLAINT", "\u00A0")), "note",
				null);
		assertValidation(takeDown(sale, listingId, takedownBody(versionOf(listingId), "COMPLAINT", "\u3000 ")), "note",
				null);
		assertNothingWritten(before, listingId);
	}

	@Test
	void takeDown_dataVersionShapes_validationOrMalformed() throws Exception {
		String listingId = liveListing().listingId();
		StopRows before = stopRows(listingId);
		String path = LISTINGS + "/" + listingId + "/takedown";

		assertValidation(takeDown(sale, listingId, takedownBody(null, "COMPLAINT", TAKEDOWN_NOTE)), "dataVersion", null);
		assertValidation(takeDown(sale, listingId, takedownBody(-1L, "COMPLAINT", TAKEDOWN_NOTE)), "dataVersion", null);
		assertMalformed(postRaw(sale, path, "not json"));
		assertMalformed(postRaw(sale, path, "{\"dataVersion\":\"x\",\"reasonGroup\":\"COMPLAINT\",\"note\":\"Ghi\"}"));
		assertMalformed(postRaw(sale, path, "{\"dataVersion\":{},\"reasonGroup\":\"COMPLAINT\",\"note\":\"Ghi\"}"));
		assertNothingWritten(before, listingId);

		Result coerced = takeDown(sale, listingId, takedownBody(String.valueOf(versionOf(listingId)), "COMPLAINT",
				TAKEDOWN_NOTE));

		assertEquals(200, coerced.status(), coerced.rawBody());
		assertEquals("URGENTLY_UNPUBLISHED", state(listingId));
	}

	/**
	 * ST-8, listing-publish BR-12: while Urgently unpublished the Sale's put live is refused with reasons.LISTING_STATE, a
	 * valid confirmation puts nothing live, and a new revision is still started, submitted and approved, nothing live.
	 */
	@Test
	void urgentlyUnpublished_putLiveApprovalRecord_nothingGoesLive() throws Exception {
		String listingId = liveWithWaiting().listingId();
		ok(takeDown(sale, listingId, takedownBody(versionOf(listingId), "SERIOUS_DATA_ERROR", TAKEDOWN_NOTE)));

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
		assertEquals("URGENTLY_UNPUBLISHED", state(listingId));
		assertEquals(0, publicationRows(listingId));
	}
}
