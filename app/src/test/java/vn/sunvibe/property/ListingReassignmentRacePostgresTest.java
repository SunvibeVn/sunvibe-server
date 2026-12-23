package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * A submission and a decision behind a reassignment of the lead on PostgreSQL (SV-394; listing BR-16, listing-publish
 * BR-7; E06-S13 spec 5.7, S13-AC-17). A transaction of the test holds the listing's row; once the command is seen waiting
 * for it, the leader gives the lead to another user and that commits, then the row is let go: the command answers by the
 * assignee of now. Nothing sleeps to order two sides (testing.md); a Linux run is required before the issue closes
 * (SV-068). Needs Docker.
 */
class ListingReassignmentRacePostgresTest extends ListingReviewApiTestBase {

	@Override
	String phonePrefix() {
		return "0857";
	}

	/** listing BR-16: the Sale who lost the lead while their submission waited submits nothing. */
	@Test
	void submitBehindReassignment_formerSale_notFoundStaysDraft() throws Exception {
		Drafting draft = listingInEffect();
		completeDraft(draft);
		long version = dataVersion(draft.listingId());
		Object before = rowsOf(draft.listingId());

		assertCode(404, "NOT_FOUND",
				behindReassignment(draft, otherSale, () -> submit(sale, draft.listingId(), "1", version)));

		assertEquals(before, rowsOf(draft.listingId()));
		assertEquals("DRAFT", revisionStatus(draft.listingId(), 1));
	}

	/** listing-publish BR-7: the reviewer who got the lead while their approval waited is not independent any more. */
	@Test
	void approveBehindReassignment_newAssignee_notIndependentNothingWritten() throws Exception {
		TestUser assignee = survey.user("Approving New Assignee", "SALE", "LISTING_REVIEWER");
		Drafting draft = pendingDrafting();
		long version = dataVersion(draft.listingId());

		assertNotIndependent(draft, assignee, approval(version));
	}

	/** listing-publish BR-7: the same for a return, which reads nothing else of the agreement. */
	@Test
	void returnBehindReassignment_newAssignee_notIndependentNothingWritten() throws Exception {
		TestUser assignee = survey.user("Returning New Assignee", "SALE", "LISTING_REVIEWER");
		Drafting draft = pendingDrafting();
		long version = dataVersion(draft.listingId());

		assertNotIndependent(draft, assignee, returnBody(version, List.of("OTHER"), NOTE));
	}

	private void assertNotIndependent(Drafting draft, TestUser assignee, Map<String, Object> decision) throws Exception {
		Object before = rowsOf(draft.listingId());

		Result answer = behindReassignment(draft, assignee, () -> decide(assignee, draft.listingId(), "1", decision));

		assertCode(403, "REVIEWER_NOT_INDEPENDENT", answer);
		assertEquals(List.of("reasons.ASSIGNED_SALE"), fields(answer));
		assertEquals(before, rowsOf(draft.listingId()));
		assertEquals("PENDING_REVIEW", revisionStatus(draft.listingId(), 1));
		assertEquals(0, decisionRows(draft.listingId()));
	}

	/** The command while the listing's row is held: seen waiting, then the lead reassigned and committed, then let go. */
	private Result behindReassignment(Drafting draft, TestUser to, Callable<Result> command) throws Exception {
		Future<Result> answer;
		try (Hold row = new Hold("select 1 from listings where id = ? for update", draft.listingId())) {
			answer = executor.submit(command);
			awaitWaiters(1);
			fixture.checklists().reassign(leader, draft.chain().leadId(), to);
		}
		return answer.get(60, TimeUnit.SECONDS);
	}

	/** The listing's row, its revisions, decisions and history as stored. */
	private List<List<Map<String, Object>>> rowsOf(String listingId) {
		return List.of(jdbc.queryForList("select * from listings where id = ?", listingId),
				jdbc.queryForList("select * from listing_revisions where listing_id = ? order by revision_no", listingId),
				jdbc.queryForList("select * from listing_revision_reviews where listing_id = ? order by revision_id",
						listingId),
				jdbc.queryForList("select * from listing_history where listing_id = ? order by id", listingId));
	}
}
