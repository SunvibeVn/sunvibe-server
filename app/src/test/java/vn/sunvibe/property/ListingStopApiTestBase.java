package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * What the stop API tests of listing-publish E06-S8 share (plan E06S8-P8): {@link ListingPublicReadApiTestBase}
 * (unchanged, with its context, its public read, its agreements and its cleanup; the stop rows go with their listing by
 * the cascade), the five stop calls over HTTP and their bodies, the open records as column maps, the snapshot of what a
 * refused command must leave as it is, and the fixtures: a live listing with an Approved revision waiting while every
 * condition holds, a paused listing, a listing urgently unpublished from a state, and an author added to a revision by
 * SQL. It adds no annotation, so its subclasses keep the context of the public read tests. Needs Docker.
 */
abstract class ListingStopApiTestBase extends ListingPublicReadApiTestBase {

	static final String STOP_NOTE = "Chủ nhà xin hoãn đến tháng sau.";
	static final String TAKEDOWN_NOTE = "Có khiếu nại về giá thuê.";
	static final String REINSTATEMENT_NOTE = "Đã xác minh với chủ nhà, đưa lại.";

	// ==================== the five calls over HTTP ====================

	Result pause(TestUser caller, String listingId, Object body) throws Exception {
		return api.post(caller, LISTINGS + "/" + listingId + "/pause", body);
	}

	Result resume(TestUser caller, String listingId, Object body) throws Exception {
		return api.post(caller, LISTINGS + "/" + listingId + "/resumption", body);
	}

	Result takeDown(TestUser caller, String listingId, Object body) throws Exception {
		return api.post(caller, LISTINGS + "/" + listingId + "/takedown", body);
	}

	Result reinstate(TestUser caller, String listingId, Object body) throws Exception {
		return api.post(caller, LISTINGS + "/" + listingId + "/reinstatement", body);
	}

	Result stops(TestUser caller, String listingId) throws Exception {
		return api.get(caller, LISTINGS + "/" + listingId + "/stops");
	}

	// ==================== the bodies ====================

	static Map<String, Object> pauseBody(Object dataVersion, Object reasonGroup, Object note) {
		Map<String, Object> body = new LinkedHashMap<>();
		putIfPresent(body, "dataVersion", dataVersion);
		putIfPresent(body, "reasonGroup", reasonGroup);
		putIfPresent(body, "note", note);
		return body;
	}

	static Map<String, Object> resumptionBody(Object dataVersion) {
		Map<String, Object> body = new LinkedHashMap<>();
		putIfPresent(body, "dataVersion", dataVersion);
		return body;
	}

	static Map<String, Object> takedownBody(Object dataVersion, Object reasonGroup, Object note) {
		return pauseBody(dataVersion, reasonGroup, note);
	}

	static Map<String, Object> reinstatementBody(Object dataVersion, Object note) {
		Map<String, Object> body = new LinkedHashMap<>();
		putIfPresent(body, "dataVersion", dataVersion);
		putIfPresent(body, "note", note);
		return body;
	}

	/** A null is left out of the body, so a test can send a body without that property. */
	private static void putIfPresent(Map<String, Object> body, String key, Object valueOrNull) {
		if (valueOrNull != null) {
			body.put(key, valueOrNull);
		}
	}

	long versionOf(String listingId) {
		return dataVersion(listingId);
	}

	/** A call that must answer 200; its answer. */
	static Result ok(Result answer) {
		assertEquals(200, answer.status(), answer.rawBody());
		return answer;
	}

	// ==================== the stop records ====================

	/** The listing's open pause row as its columns, or null. */
	Map<String, Object> openPause(String listingId) {
		List<Map<String, Object>> rows = jdbc.queryForList("select * from listing_pauses where listing_id = ? and"
				+ " resumed_at is null", listingId);
		return rows.isEmpty() ? null : rows.getFirst();
	}

	/** The listing's open takedown row as its columns, or null. */
	Map<String, Object> openTakedown(String listingId) {
		List<Map<String, Object>> rows = jdbc.queryForList("select * from listing_takedowns where listing_id = ? and"
				+ " reinstated_at is null", listingId);
		return rows.isEmpty() ? null : rows.getFirst();
	}

	/** Every pause row of the listing, oldest first, as its columns. */
	List<Map<String, Object>> pauseRows(String listingId) {
		return jdbc.queryForList("select * from listing_pauses where listing_id = ? order by paused_at, id", listingId);
	}

	/** Every takedown row of the listing, oldest first, as its columns. */
	List<Map<String, Object>> takedownRows(String listingId) {
		return jdbc.queryForList("select * from listing_takedowns where listing_id = ? order by taken_down_at, id",
				listingId);
	}

	// ==================== nothing written ====================

	/**
	 * What a refused stop command must leave as it is (spec section 7): the listing's state and row version, every row of
	 * the two stop tables, its publication row, its revisions' status, its history and its outbox rows.
	 */
	record StopRows(String listing, List<Map<String, Object>> pauses, List<Map<String, Object>> takedowns,
			List<Map<String, Object>> publications, List<String> revisions, List<String> history, List<String> outbox) {
	}

	StopRows stopRows(String listingId) {
		return new StopRows(
				jdbc.queryForObject("select state || ' ' || row_version from listings where id = ?", String.class,
						listingId),
				pauseRows(listingId), takedownRows(listingId),
				jdbc.queryForList("select listing_id, row_version, went_live_at from listing_publications"
						+ " where listing_id = ?", listingId),
				jdbc.queryForList("select revision_no || ' ' || status from listing_revisions where listing_id = ?"
						+ " order by revision_no", String.class, listingId),
				history(listingId), listingEventRows(listingId));
	}

	void assertNothingWritten(StopRows before, String listingId) {
		assertEquals(before, stopRows(listingId));
	}

	// ==================== the fixtures ====================

	/**
	 * A live listing (revision 1 put live by the Sale while every condition holds) whose revision 2 a listing reviewer
	 * approved while the unit was occupied, then the unit AVAILABLE again, as {@link #waitingApproval()} makes revision 1
	 * wait: revision 2 waits while every display condition holds. The set-up's event rows are cleared.
	 */
	Drafting liveWithWaiting() throws Exception {
		Drafting drafting = liveListing();
		String listingId = drafting.listingId();
		Result started = startRevision(sale, listingId, dataVersion(listingId));
		assertEquals(201, started.status(), started.rawBody());
		Result saved = saveContent(sale, listingId, "2", completeContentBody(dataVersion(listingId)));
		assertEquals(200, saved.status(), saved.rawBody());
		Result captured = captureTerms(sale, listingId, "2", dataVersion(listingId), "IN_EFFECT");
		assertEquals(200, captured.status(), captured.rawBody());
		Result submitted = submit(sale, listingId, "2", dataVersion(listingId));
		assertEquals(200, submitted.status(), submitted.rawBody());
		unitAvailability(drafting.chain().unitId(), "OCCUPIED");
		decided(reviewer, listingId, "2", approval(dataVersion(listingId)));
		assertEquals("APPROVED", revisionStatus(listingId, 2));
		unitAvailability(drafting.chain().unitId(), "AVAILABLE");
		clearListingEventRows(listingId);
		return drafting;
	}

	/** A live listing its assigned Sale paused; no revision waits. The set-up's event rows are cleared. */
	Drafting paused() throws Exception {
		Drafting drafting = liveListing();
		ok(pause(sale, drafting.listingId(), pauseBody(versionOf(drafting.listingId()), "OWNER_DEFERRAL", STOP_NOTE)));
		clearListingEventRows(drafting.listingId());
		return drafting;
	}

	/**
	 * A listing in the state given ({@code UNPUBLISHED}: revision 1 a Draft; {@code PUBLISHED}: a live listing;
	 * {@code PAUSED}: {@link #paused()}) urgently unpublished by the SALES_MANAGER {@code manager}, so the reviewer and the
	 * ADMIN who reinstate are never its urgent unpublisher. The set-up's event rows are cleared.
	 */
	Drafting takenDownFrom(String state) throws Exception {
		Drafting drafting = switch (state) {
			case "UNPUBLISHED" -> listingInEffect();
			case "PUBLISHED" -> liveListing();
			case "PAUSED" -> paused();
			default -> throw new IllegalArgumentException(state);
		};
		ok(takeDown(manager, drafting.listingId(), takedownBody(versionOf(drafting.listingId()), "COMPLAINT",
				TAKEDOWN_NOTE)));
		clearListingEventRows(drafting.listingId());
		return drafting;
	}

	/** The user made an author of the revision by one REVISION_SAVED history row by SQL (E06S4-D3). */
	void liveAuthor(String listingId, int revisionNo, TestUser user) {
		jdbc.update("insert into listing_history (id, listing_id, action, revision_no, actor_user_id, occurred_at)"
				+ " values (?, ?, 'REVISION_SAVED', ?, ?, ?)", ids.generateId(), listingId, revisionNo, user.userId(),
				Timestamp.from(Instant.now()));
	}

	/** The listing's agreement terminated by Sunvibe through a SALES_MANAGER, so its standing reads ended. */
	void terminated(Drafting drafting) throws Exception {
		Result answer = terminate(manager, drafting.chain().agreementId(), sunvibeTerminated("A dispute with the owner."));
		assertEquals(204, answer.status(), answer.rawBody());
	}

	/** The listing stored as archived by SQL, its row version kept. */
	void archivedBySql(String listingId) {
		assertEquals(1, jdbc.update("update listings set state = 'ARCHIVED' where id = ?", listingId));
	}
}
