package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * The reinstatement over HTTP (listing-publish US-8 AC-4, AC-5, BR-12, E-14, US-5 AC-3; E06-S8 spec section 4.4,
 * E06S8-D2, D5, D6, D7, D12, D13; ST-9, ST-10, ST-11, ST-24; Review Focus 3): an independent listing reviewer or ADMIN
 * returns an urgently unpublished listing to the state it left, the live row written back and the waiting revision tried
 * where the return may show it; neither the assigned Sale (whatever roles) nor an author of the Live revision may; every
 * refusal answers its code and writes nothing. Every takedown is {@code manager}'s unless a test says otherwise. Needs
 * Docker.
 */
class ListingReinstateApiPostgresTest extends ListingStopApiTestBase {

	@Override
	String phonePrefix() {
		return "0874";
	}

	/** ST-9: back to Published: the takedown closed, the waiting revision tried and live, its row written, one event. */
	@Test
	void reinstate_toPublished_rowWrittenWaitingTried() throws Exception {
		String listingId = liveWithWaiting().listingId();
		ok(takeDown(manager, listingId, takedownBody(versionOf(listingId), "COMPLAINT", TAKEDOWN_NOTE)));
		clearListingEventRows(listingId);
		String takedownId = (String) openTakedown(listingId).get("id");

		Result answer = reinstate(reviewer, listingId, reinstatementBody(versionOf(listingId), REINSTATEMENT_NOTE));

		assertEquals(200, answer.status(), answer.rawBody());
		assertEquals(2, answer.body().path("wentLiveRevisionNo").asInt(), answer.rawBody());
		assertEquals("PUBLISHED", answer.body().path("state").asString());
		assertClosedBy(takedownId, reviewer);
		assertEquals(List.of("REPLACED", "LIVE"), List.of(revisionStatus(listingId, 1), revisionStatus(listingId, 2)));
		// the three rows share one time; their ids are not ordered within a millisecond, so they are compared as a set
		List<String> history = history(listingId);
		assertEquals(java.util.Set.of("LISTING_REINSTATED - " + reviewer.userId(), "REVISION_REPLACED 1 -",
				"REVISION_PUT_LIVE_ON_REINSTATEMENT 2 -"), java.util.Set.copyOf(history.subList(history.size() - 3,
				history.size())));
		assertEquals(1, publicationRows(listingId));
		assertEquals(List.of(eventRow(listingId)), listingEventRows(listingId));
		assertEquals(200, publicRead(publicCodeOf(listingId)).status());
	}

	/** ST-9: back to Unpublished: no Approved revision, one holding (goes live: PUBLISHED), one failing (stays Approved). */
	@Test
	void reinstate_toUnpublished_noRowOrWaitingGoesLiveOrStaysApproved() throws Exception {
		String draftOnly = takenDownFrom("UNPUBLISHED").listingId();
		Result none = reinstate(reviewer, draftOnly, reinstatementBody(versionOf(draftOnly), REINSTATEMENT_NOTE));
		assertEquals(200, none.status(), none.rawBody());
		assertEquals("UNPUBLISHED", none.body().path("state").asString());
		assertTrue(none.body().path("wentLiveRevisionNo").isNull(), none.rawBody());
		assertEquals(0, publicationRows(draftOnly));

		String holding = waitingApproval().listingId();
		ok(takeDown(manager, holding, takedownBody(versionOf(holding), "COMPLAINT", TAKEDOWN_NOTE)));
		Result wentLive = reinstate(reviewer, holding, reinstatementBody(versionOf(holding), REINSTATEMENT_NOTE));
		assertEquals(200, wentLive.status(), wentLive.rawBody());
		assertEquals(1, wentLive.body().path("wentLiveRevisionNo").asInt(), wentLive.rawBody());
		assertEquals("PUBLISHED", wentLive.body().path("state").asString());
		assertEquals(1, publicationRows(holding));
		assertEquals("LIVE", revisionStatus(holding, 1));

		Drafting failing = waitingApproval();
		String failingId = failing.listingId();
		ok(takeDown(manager, failingId, takedownBody(versionOf(failingId), "COMPLAINT", TAKEDOWN_NOTE)));
		unitAvailability(failing.chain().unitId(), "OCCUPIED");
		Result stays = reinstate(reviewer, failingId, reinstatementBody(versionOf(failingId), REINSTATEMENT_NOTE));
		assertEquals(200, stays.status(), stays.rawBody());
		assertEquals("UNPUBLISHED", stays.body().path("state").asString());
		assertTrue(stays.body().path("wentLiveRevisionNo").isNull(), stays.rawBody());
		assertEquals("APPROVED", revisionStatus(failingId, 1));
		assertEquals(0, publicationRows(failingId));
	}

	/** ST-9, E06S8-D13: back to Paused by an ADMIN: no row, no try, the old pause open with its reason. */
	@Test
	void reinstate_toPaused_noRowNoTryPauseOpen() throws Exception {
		String listingId = liveWithWaiting().listingId();
		ok(pause(sale, listingId, pauseBody(versionOf(listingId), "OWNER_DEFERRAL", STOP_NOTE)));
		ok(takeDown(manager, listingId, takedownBody(versionOf(listingId), "COMPLAINT", TAKEDOWN_NOTE)));
		String takedownId = (String) openTakedown(listingId).get("id");

		Result answer = reinstate(admin, listingId, reinstatementBody(versionOf(listingId), REINSTATEMENT_NOTE));

		assertEquals(200, answer.status(), answer.rawBody());
		assertEquals("PAUSED", answer.body().path("state").asString(), answer.rawBody());
		assertTrue(answer.body().path("wentLiveRevisionNo").isNull(), answer.rawBody());
		assertClosedBy(takedownId, admin);
		assertEquals(0, publicationRows(listingId));
		assertEquals("APPROVED", revisionStatus(listingId, 2));
		Map<String, Object> pause = openPause(listingId);
		assertNotNull(pause);
		assertEquals(List.of("OWNER_DEFERRAL", STOP_NOTE), List.of(pause.get("reason_group"), pause.get("note")));
		assertEquals("LISTING_REINSTATED - " + admin.userId(), history(listingId).getLast());
	}

	/** ST-10: a Paused listing urgently unpublished and reinstated stays hidden until the resume, then shows. */
	@Test
	void reinstate_pausedTakenDownReinstated_hiddenUntilResume() throws Exception {
		String listingId = takenDownFrom("PAUSED").listingId();
		String code = publicCodeOf(listingId);

		ok(reinstate(reviewer, listingId, reinstatementBody(versionOf(listingId), REINSTATEMENT_NOTE)));

		assertCode(404, "NOT_FOUND", publicRead(code));
		ok(resume(sale, listingId, resumptionBody(versionOf(listingId))));
		assertEquals(200, publicRead(code).status());
	}

	/** ST-11: the assigned Sale holding ADMIN, no author: REVIEWER_NOT_INDEPENDENT reasons.ASSIGNED_SALE. */
	@Test
	void reinstate_assignedSaleEvenAsAdmin_notIndependent() throws Exception {
		TestUser assignee = survey.user("Reinstate Assignee Admin", "SALE", "ADMIN");
		Drafting drafting = takenDownFrom("PUBLISHED");
		fixture.checklists().reassign(leader, drafting.chain().leadId(), assignee);
		String listingId = drafting.listingId();
		StopRows before = stopRows(listingId);

		Result answer = reinstate(assignee, listingId, reinstatementBody(versionOf(listingId), REINSTATEMENT_NOTE));

		assertCode(403, "REVIEWER_NOT_INDEPENDENT", answer);
		assertEquals(List.of("reasons.ASSIGNED_SALE"), fields(answer));
		assertNothingWritten(before, listingId);
	}

	/** ST-11: an author of the Live revision: reasons.AUTHOR; an author who is also the assignee: both, AUTHOR first. */
	@Test
	void reinstate_liveAuthorOrBoth_notIndependentInOrder() throws Exception {
		TestUser author = survey.user("Reinstate Live Author", "LISTING_REVIEWER");
		String listingId = takenDownFrom("PUBLISHED").listingId();
		liveAuthor(listingId, 1, author);
		StopRows before = stopRows(listingId);

		Result answer = reinstate(author, listingId, reinstatementBody(versionOf(listingId), REINSTATEMENT_NOTE));

		assertCode(403, "REVIEWER_NOT_INDEPENDENT", answer);
		assertEquals(List.of("reasons.AUTHOR"), fields(answer));
		assertNothingWritten(before, listingId);

		TestUser both = survey.user("Reinstate Author Assignee", "SALE", "LISTING_REVIEWER");
		Drafting drafting = takenDownFrom("PUBLISHED");
		liveAuthor(drafting.listingId(), 1, both);
		fixture.checklists().reassign(leader, drafting.chain().leadId(), both);
		StopRows bothBefore = stopRows(drafting.listingId());

		Result bothAnswer = reinstate(both, drafting.listingId(), reinstatementBody(versionOf(drafting.listingId()),
				REINSTATEMENT_NOTE));

		assertCode(403, "REVIEWER_NOT_INDEPENDENT", bothAnswer);
		assertEquals(List.of("reasons.AUTHOR", "reasons.ASSIGNED_SALE"), fields(bothAnswer));
		assertNothingWritten(bothBefore, drafting.listingId());
	}

	/** Review Focus 3: a reviewer who authored only the revision the Live one was copied from is an author (E06S4-D3). */
	@Test
	void reinstate_liveAuthorThroughCopyChain_notIndependent() throws Exception {
		TestUser sourceAuthor = survey.user("Reinstate Copy Source Author", "LISTING_REVIEWER");
		String listingId = liveListing().listingId();
		liveAuthor(listingId, 1, sourceAuthor);
		Result copied = copy(sale, listingId, "1", versionOf(listingId));
		assertEquals(201, copied.status(), copied.rawBody());
		ok(submit(sale, listingId, "2", versionOf(listingId)));
		decided(reviewer, listingId, "2", approval(versionOf(listingId)));
		assertEquals("LIVE", revisionStatus(listingId, 2), "the approval's try put the copy live");
		ok(takeDown(manager, listingId, takedownBody(versionOf(listingId), "COMPLAINT", TAKEDOWN_NOTE)));
		StopRows before = stopRows(listingId);

		Result answer = reinstate(sourceAuthor, listingId, reinstatementBody(versionOf(listingId), REINSTATEMENT_NOTE));

		assertCode(403, "REVIEWER_NOT_INDEPENDENT", answer);
		assertEquals(List.of("reasons.AUTHOR"), fields(answer));
		assertNothingWritten(before, listingId);
	}

	/** ST-11: SALE, SALE_LEADER, SALES_MANAGER, CUSTOMER 403 FORBIDDEN, the SALE also with a malformed id. */
	@Test
	void reinstate_otherRoles_forbiddenSaleAlsoMalformedId() throws Exception {
		String listingId = takenDownFrom("PUBLISHED").listingId();
		StopRows before = stopRows(listingId);
		Map<String, Object> body = reinstatementBody(versionOf(listingId), REINSTATEMENT_NOTE);

		assertCode(403, "FORBIDDEN", reinstate(sale, listingId, body));
		assertCode(403, "FORBIDDEN", reinstate(leader, listingId, body));
		assertCode(403, "FORBIDDEN", reinstate(manager, listingId, body));
		assertCode(403, "FORBIDDEN", reinstate(customer, listingId, body));
		assertCode(403, "FORBIDDEN", reinstate(sale, "not-an-id", body));
		assertNothingWritten(before, listingId);
	}

	@Test
	void reinstate_unknownId_oneNotFound() throws Exception {
		Map<String, Object> body = reinstatementBody(0L, REINSTATEMENT_NOTE);

		Result unknown = reinstate(reviewer, UNKNOWN, body);
		Result malformed = reinstate(reviewer, "not-an-id", body);

		assertCode(404, "NOT_FOUND", unknown);
		assertEquals(bodyWithoutCorrelation(unknown), bodyWithoutCorrelation(malformed));
	}

	@Test
	void reinstate_noToken_unauthorized() throws Exception {
		String listingId = takenDownFrom("PUBLISHED").listingId();
		StopRows before = stopRows(listingId);

		assertCode(401, "UNAUTHORIZED", reinstate(null, listingId, reinstatementBody(versionOf(listingId),
				REINSTATEMENT_NOTE)));
		assertNothingWritten(before, listingId);
	}

	@Test
	void reinstate_blankNote_validation() throws Exception {
		String listingId = takenDownFrom("PUBLISHED").listingId();
		StopRows before = stopRows(listingId);

		assertValidation(reinstate(reviewer, listingId, reinstatementBody(versionOf(listingId), "   ")), "note", null);
		assertValidation(reinstate(reviewer, listingId, reinstatementBody(versionOf(listingId), null)), "note", null);
		assertNothingWritten(before, listingId);
	}

	@Test
	void reinstate_noteOfUnicodeSpacesOnly_validationNote() throws Exception {
		String listingId = takenDownFrom("PUBLISHED").listingId();
		StopRows before = stopRows(listingId);

		assertValidation(reinstate(reviewer, listingId, reinstatementBody(versionOf(listingId), "\u00A0")), "note",
				null);
		assertValidation(reinstate(reviewer, listingId, reinstatementBody(versionOf(listingId), "\u3000 ")), "note",
				null);
		assertNothingWritten(before, listingId);
	}

	/** ST-11: Published, Paused and Unpublished listings: 409 LISTING_STATE_CONFLICT, nothing written. */
	@Test
	void reinstate_notUrgentlyUnpublished_stateConflict() throws Exception {
		for (String listingId : List.of(liveListing().listingId(), paused().listingId(),
				listingInEffect().listingId())) {
			StopRows before = stopRows(listingId);

			assertCode(409, "LISTING_STATE_CONFLICT", reinstate(reviewer, listingId,
					reinstatementBody(versionOf(listingId), REINSTATEMENT_NOTE)));
			assertNothingWritten(before, listingId);
		}
	}

	@Test
	void reinstate_archivedStoredOrEnded_archived() throws Exception {
		String stored = takenDownFrom("PUBLISHED").listingId();
		archivedBySql(stored);
		StopRows storedBefore = stopRows(stored);

		assertCode(409, "LISTING_ARCHIVED", reinstate(reviewer, stored, reinstatementBody(versionOf(stored),
				REINSTATEMENT_NOTE)));
		assertNothingWritten(storedBefore, stored);

		Drafting ended = takenDownFrom("PUBLISHED");
		terminated(ended);
		StopRows endedBefore = stopRows(ended.listingId());
		assertCode(409, "LISTING_ARCHIVED", reinstate(admin, ended.listingId(),
				reinstatementBody(versionOf(ended.listingId()), REINSTATEMENT_NOTE)));
		assertNothingWritten(endedBefore, ended.listingId());
	}

	@Test
	void reinstate_staleVersion_concurrent() throws Exception {
		String listingId = takenDownFrom("PUBLISHED").listingId();
		StopRows before = stopRows(listingId);

		assertCode(409, "CONCURRENT_MODIFICATION", reinstate(reviewer, listingId,
				reinstatementBody(versionOf(listingId) - 1, REINSTATEMENT_NOTE)));
		assertNothingWritten(before, listingId);
	}

	/**
	 * ST-11, E06S8-D12: allowed are the urgent unpublisher when eligible, a reviewer who authored the waiting Approved
	 * revision but not the Live one, and on a return to Unpublished (no Live revision) any reviewer who is not the
	 * assignee.
	 */
	@Test
	void reinstate_eligibleCases_allowed() throws Exception {
		String byReviewer = liveListing().listingId();
		ok(takeDown(reviewer, byReviewer, takedownBody(versionOf(byReviewer), "SUSPECTED_FRAUD", TAKEDOWN_NOTE)));
		String takedownId = (String) openTakedown(byReviewer).get("id");
		ok(reinstate(reviewer, byReviewer, reinstatementBody(versionOf(byReviewer), REINSTATEMENT_NOTE)));
		assertClosedBy(takedownId, reviewer);

		TestUser waitingAuthor = survey.user("Reinstate Waiting Author", "LISTING_REVIEWER");
		String waiting = liveWithWaiting().listingId();
		liveAuthor(waiting, 2, waitingAuthor);
		ok(takeDown(manager, waiting, takedownBody(versionOf(waiting), "COMPLAINT", TAKEDOWN_NOTE)));
		ok(reinstate(waitingAuthor, waiting, reinstatementBody(versionOf(waiting), REINSTATEMENT_NOTE)));
		assertEquals("PUBLISHED", state(waiting));

		TestUser draftAuthor = survey.user("Reinstate Draft Author", "LISTING_REVIEWER");
		String unpublished = takenDownFrom("UNPUBLISHED").listingId();
		liveAuthor(unpublished, 1, draftAuthor);
		ok(reinstate(draftAuthor, unpublished, reinstatementBody(versionOf(unpublished), REINSTATEMENT_NOTE)));
		assertEquals("UNPUBLISHED", state(unpublished));
		assertNull(openTakedown(unpublished));
	}

	@Test
	void reinstate_dataVersionShapes_validationOrMalformed() throws Exception {
		String listingId = takenDownFrom("PUBLISHED").listingId();
		StopRows before = stopRows(listingId);
		String path = LISTINGS + "/" + listingId + "/reinstatement";

		assertValidation(reinstate(reviewer, listingId, reinstatementBody(null, REINSTATEMENT_NOTE)), "dataVersion",
				null);
		assertValidation(reinstate(reviewer, listingId, reinstatementBody(-1L, REINSTATEMENT_NOTE)), "dataVersion",
				null);
		assertMalformed(postRaw(reviewer, path, "not json"));
		assertMalformed(postRaw(reviewer, path, "{\"dataVersion\":\"x\",\"note\":\"Ghi\"}"));
		assertMalformed(postRaw(reviewer, path, "{\"dataVersion\":{},\"note\":\"Ghi\"}"));
		assertNothingWritten(before, listingId);

		Result coerced = reinstate(reviewer, listingId, reinstatementBody(String.valueOf(versionOf(listingId)),
				REINSTATEMENT_NOTE));

		assertEquals(200, coerced.status(), coerced.rawBody());
		assertEquals("PUBLISHED", state(listingId));
	}

	/** The takedown closed by the caller at a time with the reinstatement's note, and the history row. */
	private void assertClosedBy(String takedownId, TestUser caller) {
		Map<String, Object> takedown = jdbc.queryForMap("select * from listing_takedowns where id = ?", takedownId);
		assertEquals(caller.userId(), takedown.get("reinstated_by"));
		assertNotNull(takedown.get("reinstated_at"));
		assertEquals(REINSTATEMENT_NOTE, takedown.get("reinstatement_note"));
		String listingId = (String) takedown.get("listing_id");
		assertTrue(history(listingId).contains("LISTING_REINSTATED - " + caller.userId()), history(listingId).toString());
	}
}
