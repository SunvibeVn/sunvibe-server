package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * The handling reason of an approval over HTTP (listing-publish US-4 AC-7, BR-7, BR-12, E-19; E06-S9 spec E06S9-D11,
 * ST-8, ST-15; Review Focus 3): a listing whose unit and mode hold open takedown marks is approved only with a handling
 * reason, which writes one handling row per mark and clears every mark of the unit and mode; a return or a rejection
 * leaves them; a reason with no mark, a reason with a return and a reason out of its bounds are refused; the terms check
 * and the reviewer's independence answer first. The reason reaches no log line, error body, history row or event. Needs
 * Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class ListingTakedownHandlingApiPostgresTest extends ListingArchiveApiTestBase {

	private static final String MARKER = "MARKER-0000-HANDLING-NOTE";
	private static final String HANDLING = "Đã xác minh với chủ nhà";
	private static final String SMILE = new String(Character.toChars(0x1F600));

	@Override
	String phonePrefix() {
		return "0886";
	}

	/** ST-8: a mark and no handling reason: 409 TAKEDOWN_HANDLING_MISMATCH handlingNote.REQUIRED, nothing written. */
	@Test
	void approve_markWithoutHandling_mismatchRequiredNothingWritten() throws Exception {
		Drafting old = markedEarlier();
		String listingId = pendingOn(old.chain().agreementId());
		ArchiveRows before = archiveRows(listingId);

		Result answer = decide(reviewer, listingId, "1", approval(versionOf(listingId)));

		assertMismatch(answer, "handlingNote.REQUIRED");
		assertAll(
				() -> assertNothingArchived(before, listingId),
				() -> assertEquals(List.of(), handlingRows(listingId)),
				() -> assertEquals(1, markCount(listingId)));
	}

	/**
	 * ST-8, ST-15: a mark and a handling reason: 200, one handling row with the normalized reason, the history row, the
	 * marks read 0 for this listing and for a later listing of the unit; the reason in no log line, history row or event.
	 */
	@Test
	void approve_markWithHandling_handledMarksCleared(CapturedOutput output) throws Exception {
		Drafting old = markedEarlier();
		String takedownId = String.valueOf(takedownRows(old.listingId()).getFirst().get("id"));
		String listingId = pendingOn(old.chain().agreementId());
		clearListingEventRows(listingId);

		Result answer = decide(reviewer, listingId, "1", approvalHandling(versionOf(listingId), "  " + HANDLING + " "
				+ MARKER + "\r\n"));

		assertEquals(200, answer.status(), answer.rawBody());
		List<Map<String, Object>> rows = handlingRows(listingId);
		assertEquals(1, rows.size(), rows.toString());
		assertEquals(List.of(takedownId, listingId, 1, HANDLING + " " + MARKER, reviewer.userId()), List.of(
				rows.getFirst().get("takedown_id"), rows.getFirst().get("listing_id"), rows.getFirst().get("revision_no"),
				rows.getFirst().get("note"), rows.getFirst().get("handled_by")));
		assertTrue(history(listingId).contains("TAKEDOWN_MARKS_HANDLED 1 " + reviewer.userId()),
				history(listingId).toString());
		assertEquals(0, markCount(listingId));
		ok(archive(sale, listingId, archiveBody(versionOf(listingId), "OTHER", null)));
		String later = newListing(sale, old.chain().agreementId());
		assertEquals(0, markCount(later), "a later listing of the unit reads no mark");
		assertFalse(output.getAll().contains(MARKER), "a log line holds the handling reason");
		assertFalse(answer.rawBody().contains(MARKER), answer.rawBody());
		List<String> historyRows = jdbc.queryForList("select concat_ws(' ', id, listing_id, action, revision_no::text,"
				+ " actor_user_id, occurred_at::text) from listing_history where listing_id = ?", String.class, listingId);
		historyRows.forEach(row -> assertFalse(row.contains(MARKER), row));
		jdbc.queryForList("select payload::text from outbox_events where aggregate_type = 'listing' and aggregate_id"
				+ " = ?", String.class, listingId).forEach(payload -> assertFalse(payload.contains(MARKER), payload));
	}

	/**
	 * Review Focus 3: two earlier listings of the unit and mode left marks: one handling reason handles both, one row
	 * each with the same reason; a later listing reads 0.
	 */
	@Test
	void approve_twoMarks_handledOnceEachLaterListingClear() throws Exception {
		Drafting first = markedEarlier();
		String agreementId = first.chain().agreementId();
		String second = newListing(sale, agreementId);
		ok(takeDown(manager, second, takedownBody(versionOf(second), "SUSPECTED_FRAUD", TAKEDOWN_NOTE)));
		ok(archive(sale, second, archiveBody(versionOf(second), "OTHER", null)));
		String listingId = pendingOn(agreementId);
		assertEquals(2, markCount(listingId), "the fixture");

		ok(decide(reviewer, listingId, "1", approvalHandling(versionOf(listingId), HANDLING)));

		List<Map<String, Object>> rows = handlingRows(listingId);
		assertAll(
				() -> assertEquals(2, rows.size(), rows.toString()),
				() -> assertEquals(List.of(HANDLING, HANDLING), rows.stream().map(row -> row.get("note")).toList()),
				() -> assertEquals(0, markCount(listingId)));
		ok(archive(sale, listingId, archiveBody(versionOf(listingId), "OTHER", null)));
		assertEquals(0, markCount(newListing(sale, agreementId)), "a later listing reads no mark");
	}

	/** ST-8 (US-4 AC-7): a return and a rejection answer 200 and leave the mark open. */
	@Test
	void returnOrReject_mark_leftOpen() throws Exception {
		Drafting returnedOld = markedEarlier();
		String returned = pendingOn(returnedOld.chain().agreementId());
		Drafting rejectedOld = markedEarlier();
		String rejected = pendingOn(rejectedOld.chain().agreementId());

		ok(decide(reviewer, returned, "1", returnBody(versionOf(returned), List.of("OTHER"), NOTE)));
		ok(decide(reviewer, rejected, "1", rejection(versionOf(rejected), "WRONG_UNIT", NOTE)));

		assertAll(
				() -> assertEquals(1, markCount(returned)),
				() -> assertEquals(1, markCount(rejected)),
				() -> assertEquals(List.of(), handlingRows(returned)),
				() -> assertEquals(List.of(), handlingRows(rejected)));
	}

	/** ST-8 (blank is none): a mark and a blank handling reason: REQUIRED, not 500, nothing written. */
	@Test
	void approve_markBlankHandling_mismatchRequired() throws Exception {
		Drafting old = markedEarlier();
		String listingId = pendingOn(old.chain().agreementId());
		ArchiveRows before = archiveRows(listingId);

		assertMismatch(decide(reviewer, listingId, "1", approvalHandling(versionOf(listingId), " \n ")),
				"handlingNote.REQUIRED");
		assertNothingArchived(before, listingId);
	}

	/** ST-8: a handling reason and no mark: 409 handlingNote.NOT_EXPECTED, nothing written. */
	@Test
	void approve_noMarkWithHandling_mismatchNotExpected() throws Exception {
		String listingId = pendingDrafting().listingId();
		ArchiveRows before = archiveRows(listingId);

		assertMismatch(decide(reviewer, listingId, "1", approvalHandling(versionOf(listingId), HANDLING)),
				"handlingNote.NOT_EXPECTED");
		assertNothingArchived(before, listingId);
	}

	/** E06S9-D11: a handling reason with a return: 400 with the entry decisionMatchesOutcome. */
	@Test
	void return_withHandlingNote_decisionMatchesOutcome() throws Exception {
		String listingId = pendingDrafting().listingId();
		Map<String, Object> body = returnBody(versionOf(listingId), List.of("OTHER"), NOTE);
		body.put("handlingNote", HANDLING);

		assertValidation(decide(reviewer, listingId, "1", body), "decisionMatchesOutcome", null);
		assertEquals("PENDING_REVIEW", revisionStatus(listingId, 1));
	}

	/** ST-8: a handling reason over its bounds: 400 with the entry handlingNote; its value in no body or log line. */
	@Test
	void approve_handlingNoteBounds_validationEntry(CapturedOutput output) throws Exception {
		Drafting old = markedEarlier();
		String listingId = pendingOn(old.chain().agreementId());
		List<Result> answers = new ArrayList<>();

		answers.add(decide(reviewer, listingId, "1", approvalHandling(versionOf(listingId), MARKER + "a".repeat(4_001))));
		answers.add(decide(reviewer, listingId, "1", approvalHandling(versionOf(listingId), MARKER
				+ SMILE.repeat(1_001))));

		for (Result answer : answers) {
			assertValidation(answer, "handlingNote", null);
			assertFalse(answer.rawBody().contains(MARKER), answer.rawBody());
		}
		assertFalse(output.getAll().contains(MARKER), "a log line holds the handling reason");
		assertEquals(1, markCount(listingId));
	}

	/** ST-8: a marked listing whose revision's terms no longer match: REVISION_TERMS_MISMATCH answers first. */
	@Test
	void approve_termsMismatch_beforeHandling() throws Exception {
		Drafting old = markedEarlier();
		String listingId = pendingOn(old.chain().agreementId());
		jdbc.update("update listing_revisions set terms_monthly_rent = terms_monthly_rent + 1 where listing_id = ?",
				listingId);

		assertCode(409, "REVISION_TERMS_MISMATCH", decide(reviewer, listingId, "1", approval(versionOf(listingId))));
	}

	/**
	 * ST-8: the reviewer's independence answers before the marks: an author of the revision and the assigned Sale holding
	 * the reviewer role are refused 403 REVIEWER_NOT_INDEPENDENT, with no handling reason sent.
	 */
	@Test
	void approve_authorOrAssignedSale_refusedBeforeMarks() throws Exception {
		Drafting old = markedEarlier();
		String listingId = pendingOn(old.chain().agreementId());
		liveAuthor(listingId, 1, reviewer);

		Result byAuthor = decide(reviewer, listingId, "1", approval(versionOf(listingId)));

		Drafting otherOld = markedEarlier();
		String other = pendingOn(otherOld.chain().agreementId());
		TestUser assigned = survey.user("Handling Assigned Reviewer", "SALE", "LISTING_REVIEWER");
		fixture.checklists().reassign(leader, otherOld.chain().leadId(), assigned);
		Result byAssigned = decide(assigned, other, "1", approval(versionOf(other)));

		assertAll(
				() -> assertCode(403, "REVIEWER_NOT_INDEPENDENT", byAuthor),
				() -> assertEquals(List.of("reasons.AUTHOR"), fields(byAuthor)),
				() -> assertCode(403, "REVIEWER_NOT_INDEPENDENT", byAssigned),
				() -> assertEquals(List.of("reasons.ASSIGNED_SALE"), fields(byAssigned)));
	}

	/** The marks a manager reads on the listing. */
	private int markCount(String listingId) throws Exception {
		return ok(marks(manager, listingId)).body().path("count").asInt(-1);
	}

	private static void assertMismatch(Result answer, String entry) {
		assertCode(409, "TAKEDOWN_HANDLING_MISMATCH", answer);
		assertEquals("The handling reason does not match the open takedown marks.",
				answer.body().path("message").asString(), answer.rawBody());
		assertEquals(List.of(entry), fields(answer), answer.rawBody());
	}
}
