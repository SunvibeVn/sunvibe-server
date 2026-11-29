package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * The resume over HTTP (listing-publish US-8 AC-2, AC-5, BR-10, BR-11, BR-12, US-5 AC-3; E06-S8 spec section 4.2,
 * E06S8-D5, D6, D7; ST-3, ST-4, ST-5, ST-24): the Sale or a manager resumes a Paused listing without a review; the pause
 * is closed, the live row written again from the Live revision, the waiting Approved revision tried, and the listing
 * shows again once every display condition holds; every refusal answers its code and writes nothing. Needs Docker.
 */
class ListingResumeApiPostgresTest extends ListingStopApiTestBase {

	@Override
	String phonePrefix() {
		return "0872";
	}

	/** ST-3: by the Sale and by a manager: the pause closed, the row written back, history, one event, shown again. */
	@Test
	void resume_saleOrManager_publishedRowWrittenShownAgain() throws Exception {
		for (TestUser caller : List.of(sale, manager)) {
			String listingId = paused().listingId();
			long version = versionOf(listingId);
			String pauseId = (String) openPause(listingId).get("id");

			Result answer = resume(caller, listingId, resumptionBody(version));

			assertEquals(200, answer.status(), answer.rawBody());
			assertEquals("PUBLISHED", answer.body().path("state").asString(), answer.rawBody());
			assertEquals(version + 1, answer.body().path("dataVersion").asLong(), answer.rawBody());
			assertTrue(answer.body().path("wentLiveRevisionNo").isNull(), answer.rawBody());
			Map<String, Object> pause = jdbc.queryForMap("select * from listing_pauses where id = ?", pauseId);
			assertEquals(caller.userId(), pause.get("resumed_by"), "the pause closed by the caller");
			assertNotNull(pause.get("resumed_at"));
			assertEquals(1, publicationRows(listingId), "the live row written again");
			assertEquals(wentLiveAt(listingId, 1), jdbc.queryForObject("select went_live_at from listing_publications"
					+ " where listing_id = ?", Timestamp.class, listingId));
			assertEquals("LISTING_RESUMED - " + caller.userId(), history(listingId).getLast());
			assertEquals(List.of(eventRow(listingId)), listingEventRows(listingId));
			assertEquals(200, publicRead(publicCodeOf(listingId)).status());
		}
	}

	/** ST-3, BR-10, brief section 8 example 7: past the confirmation's deadline the resume succeeds, hidden until confirmed. */
	@Test
	void resume_confirmationPastDeadline_succeedsHiddenUntilConfirmed() throws Exception {
		String listingId = paused().listingId();
		confirmedDaysAgo(listingId, 15);

		Result answer = resume(sale, listingId, resumptionBody(versionOf(listingId)));

		assertEquals(200, answer.status(), answer.rawBody());
		assertEquals("PUBLISHED", state(listingId));
		assertCode(404, "NOT_FOUND", publicRead(publicCodeOf(listingId)));
		Result recorded = recordFreshness(sale, listingId, validRecord(versionOf(listingId)));
		assertEquals(201, recorded.status(), recorded.rawBody());
		assertEquals(200, publicRead(publicCodeOf(listingId)).status());
	}

	/** ST-4: the waiting Approved revision holding goes live on the resume, the former one Replaced, its row the new one. */
	@Test
	void resume_approvedHolding_goesLiveReplacesFormer() throws Exception {
		String listingId = liveWithWaiting().listingId();
		ok(pause(sale, listingId, pauseBody(versionOf(listingId), "CONTENT_EDIT", STOP_NOTE)));
		clearListingEventRows(listingId);

		Result answer = resume(sale, listingId, resumptionBody(versionOf(listingId)));

		assertEquals(200, answer.status(), answer.rawBody());
		assertEquals(2, answer.body().path("wentLiveRevisionNo").asInt(), answer.rawBody());
		assertEquals("PUBLISHED", answer.body().path("state").asString());
		assertEquals(List.of("REPLACED", "LIVE"), List.of(revisionStatus(listingId, 1), revisionStatus(listingId, 2)));
		// the three rows share one time; their ids are not ordered within a millisecond, so they are compared as a set
		List<String> history = history(listingId);
		assertEquals(java.util.Set.of("LISTING_RESUMED - " + sale.userId(), "REVISION_REPLACED 1 -",
				"REVISION_PUT_LIVE_ON_RESUME 2 -"), java.util.Set.copyOf(history.subList(history.size() - 3,
				history.size())));
		assertEquals(wentLiveAt(listingId, 2), jdbc.queryForObject("select went_live_at from listing_publications"
				+ " where listing_id = ?", Timestamp.class, listingId));
		assertEquals(List.of(eventRow(listingId)), listingEventRows(listingId));
		assertEquals(200, publicRead(publicCodeOf(listingId)).status());
	}

	/** ST-4: the waiting revision not holding stays Approved; the publication read lists its reasons. */
	@Test
	void resume_approvedNotHolding_staysApprovedReasonsListed() throws Exception {
		Drafting drafting = liveWithWaiting();
		String listingId = drafting.listingId();
		ok(pause(sale, listingId, pauseBody(versionOf(listingId), "CONTENT_EDIT", STOP_NOTE)));
		unitAvailability(drafting.chain().unitId(), "OCCUPIED");

		Result answer = resume(sale, listingId, resumptionBody(versionOf(listingId)));

		assertEquals(200, answer.status(), answer.rawBody());
		assertTrue(answer.body().path("wentLiveRevisionNo").isNull(), answer.rawBody());
		assertEquals(List.of("LIVE", "APPROVED"), List.of(revisionStatus(listingId, 1), revisionStatus(listingId, 2)));
		Result publication = ok(publication(sale, listingId));
		List<String> reasons = new ArrayList<>();
		publication.body().path("approved").path("display").path("reasons").forEach(reason -> reasons.add(
				reason.asString()));
		assertEquals(List.of("UNIT_NOT_AVAILABLE"), reasons, publication.rawBody());
	}

	/** ST-5: a listing not Paused: 409 LISTING_STATE_CONFLICT, nothing written. */
	@Test
	void resume_notPaused_stateConflictNothingWritten() throws Exception {
		for (String listingId : List.of(liveListing().listingId(), listingInEffect().listingId(),
				takenDownFrom("PAUSED").listingId())) {
			StopRows before = stopRows(listingId);

			assertCode(409, "LISTING_STATE_CONFLICT", resume(manager, listingId, resumptionBody(versionOf(listingId))));
			assertNothingWritten(before, listingId);
		}
	}

	/** ST-5: archived, stored and because the agreement ended: 409 LISTING_ARCHIVED, nothing written. */
	@Test
	void resume_archivedStoredOrEnded_archived() throws Exception {
		String stored = paused().listingId();
		archivedBySql(stored);
		StopRows storedBefore = stopRows(stored);

		assertCode(409, "LISTING_ARCHIVED", resume(sale, stored, resumptionBody(versionOf(stored))));
		assertNothingWritten(storedBefore, stored);

		Drafting ended = paused();
		terminated(ended);
		StopRows endedBefore = stopRows(ended.listingId());
		assertCode(409, "LISTING_ARCHIVED", resume(sale, ended.listingId(), resumptionBody(versionOf(ended.listingId()))));
		assertNothingWritten(endedBefore, ended.listingId());
	}

	@Test
	void resume_staleVersion_concurrent() throws Exception {
		String listingId = paused().listingId();
		StopRows before = stopRows(listingId);

		assertCode(409, "CONCURRENT_MODIFICATION", resume(sale, listingId, resumptionBody(versionOf(listingId) - 1)));
		assertNothingWritten(before, listingId);
	}

	@Test
	void resume_reviewerOrCustomer_forbiddenAlsoMalformedId() throws Exception {
		String listingId = paused().listingId();
		StopRows before = stopRows(listingId);
		Map<String, Object> body = resumptionBody(versionOf(listingId));

		assertCode(403, "FORBIDDEN", resume(reviewer, listingId, body));
		assertCode(403, "FORBIDDEN", resume(customer, listingId, body));
		assertCode(403, "FORBIDDEN", resume(reviewer, "not-an-id", body));
		assertNothingWritten(before, listingId);
	}

	@Test
	void resume_otherSaleOrUnknownId_oneNotFound() throws Exception {
		String listingId = paused().listingId();
		StopRows before = stopRows(listingId);
		Map<String, Object> body = resumptionBody(versionOf(listingId));

		Result otherSaleAnswer = resume(otherSale, listingId, body);
		Result unknownAnswer = resume(sale, UNKNOWN, body);

		assertCode(404, "NOT_FOUND", otherSaleAnswer);
		assertEquals(bodyWithoutCorrelation(otherSaleAnswer), bodyWithoutCorrelation(unknownAnswer));
		assertNothingWritten(before, listingId);
	}

	@Test
	void resume_noToken_unauthorized() throws Exception {
		String listingId = paused().listingId();
		StopRows before = stopRows(listingId);

		assertCode(401, "UNAUTHORIZED", resume(null, listingId, resumptionBody(versionOf(listingId))));
		assertNothingWritten(before, listingId);
	}

	/** ST-24: dataVersion missing, negative, unreadable; a numeric string read as the number. */
	@Test
	void resume_dataVersionShapes_validationOrMalformed() throws Exception {
		String listingId = paused().listingId();
		StopRows before = stopRows(listingId);
		String path = LISTINGS + "/" + listingId + "/resumption";

		assertValidation(resume(sale, listingId, resumptionBody(null)), "dataVersion", null);
		assertValidation(resume(sale, listingId, resumptionBody(-1L)), "dataVersion", null);
		assertMalformed(postRaw(sale, path, "not json"));
		assertMalformed(postRaw(sale, path, "{\"dataVersion\":\"x\"}"));
		assertMalformed(postRaw(sale, path, "{\"dataVersion\":{}}"));
		assertNothingWritten(before, listingId);

		Result coerced = resume(sale, listingId, resumptionBody(String.valueOf(versionOf(listingId))));

		assertEquals(200, coerced.status(), coerced.rawBody());
		assertEquals("PUBLISHED", state(listingId));
	}

	private Timestamp wentLiveAt(String listingId, int revisionNo) {
		return jdbc.queryForObject("select went_live_at from listing_revisions where listing_id = ? and revision_no = ?",
				Timestamp.class, listingId, revisionNo);
	}
}
