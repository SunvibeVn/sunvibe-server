package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;

/**
 * A person's archive over HTTP (listing-publish US-9 AC-2, AC-3, AC-5, listing BR-16; E06-S9 spec section 4.1,
 * E06S9-D2, D3, D5, D6; ST-2 to ST-4, ST-19 archive half; Review Focus 1 and 2): the assigned Sale or a manager archives
 * a listing from each unarchived state with a reason group and an optional note; it leaves the public read from the
 * commit with its record, its waiting revisions cancelled, its history and one event; a takedown stays open; every
 * refusal answers its code and writes nothing; an archived listing takes no command while its reads answer; a new listing
 * starts clean. The note reaches no log line, error body, history row or event. Needs Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class ListingArchiveApiPostgresTest extends ListingArchiveApiTestBase {

	private static final String SMILE = new String(Character.toChars(0x1F600));
	private static final String MARKER = "MARKER-0000-ARCHIVE-NOTE";

	@Override
	String phonePrefix() {
		return "0882";
	}

	@Test
	void archive_noToken_unauthorized() throws Exception {
		String listingId = liveListing().listingId();
		ArchiveRows before = archiveRows(listingId);

		assertCode(401, "UNAUTHORIZED", archive(null, listingId, archiveBody(versionOf(listingId), "OTHER", null)));
		assertNothingArchived(before, listingId);
	}

	/** E06S9-D2 (listing BR-16): LISTING_REVIEWER and CUSTOMER 403, also with a malformed id; nothing written. */
	@Test
	void archive_reviewerOrCustomer_forbidden() throws Exception {
		String listingId = liveListing().listingId();
		ArchiveRows before = archiveRows(listingId);
		Map<String, Object> body = archiveBody(versionOf(listingId), "OTHER", ARCHIVE_NOTE);

		assertCode(403, "FORBIDDEN", archive(reviewer, listingId, body));
		assertCode(403, "FORBIDDEN", archive(customer, listingId, body));
		assertCode(403, "FORBIDDEN", archive(reviewer, "not-an-id", body));
		assertNothingArchived(before, listingId);
	}

	/** E06S9-D2 (listing BR-5): another SALE, an unknown and a malformed id: the one 404 body; nothing written. */
	@Test
	void archive_otherSaleUnknownOrMalformedId_oneNotFound() throws Exception {
		String listingId = liveListing().listingId();
		ArchiveRows before = archiveRows(listingId);
		Map<String, Object> body = archiveBody(versionOf(listingId), "OTHER", ARCHIVE_NOTE);

		assertAll(
				() -> assertNotFound(archive(otherSale, listingId, body)),
				() -> assertNotFound(archive(sale, UNKNOWN, body)),
				() -> assertNotFound(archive(sale, "not-an-id", body)));
		assertNothingArchived(before, listingId);
	}

	/** Spec 4.1, E06S9-D3: each broken shape its one entry; a body that is not JSON MALFORMED_REQUEST; no note echoed. */
	@Test
	void archive_badBodies_validationEntries(CapturedOutput output) throws Exception {
		String listingId = liveListing().listingId();
		ArchiveRows before = archiveRows(listingId);
		long version = versionOf(listingId);
		List<Result> answers = new ArrayList<>();
		Map<String, Map<String, Object>> bodies = new LinkedHashMap<>();
		bodies.put("dataVersion", archiveBody(null, "OTHER", MARKER));
		bodies.put("dataVersion negative", archiveBody(-1L, "OTHER", MARKER));
		bodies.put("reasonGroup", archiveBody(version, null, MARKER));
		bodies.put("reasonGroup of the system", archiveBody(version, "AGREEMENT_ENDED", MARKER));
		bodies.put("reasonGroup unknown", archiveBody(version, "SOLD", MARKER));
		bodies.put("note of 4,001 units", archiveBody(version, "OTHER", MARKER + "a".repeat(4001)));
		bodies.put("note of 1,001 code points", archiveBody(version, "OTHER", MARKER + SMILE.repeat(1001)));
		bodies.put("note with a control character", archiveBody(version, "OTHER", MARKER + " \u0007"));

		for (Map.Entry<String, Map<String, Object>> body : bodies.entrySet()) {
			Result answer = archive(sale, listingId, body.getValue());
			answers.add(answer);
			assertValidation(answer, body.getKey().split(" ")[0], null);
		}
		Result malformed = postRaw(sale, LISTINGS + "/" + listingId + "/archive", "not json " + MARKER);
		answers.add(malformed);

		assertMalformed(malformed);
		for (Result answer : answers) {
			assertFalse(answer.rawBody().contains(MARKER), answer.rawBody());
		}
		assertFalse(output.getAll().contains(MARKER), "a log line holds the note");
		assertNothingArchived(before, listingId);
	}

	/**
	 * ST-3: from each of the four unarchived states, by the assigned SALE: 200 with ARCHIVED and the new version; the
	 * stored row, the archive row with group, note, actor, time and state left; the waiting revisions cancelled, Live
	 * kept; no publication row; the public read 404 from the commit; the history entries the archive adds and one listing
	 * event. The entries are compared without their order: the rows of one command share their time and their ids are
	 * ULIDs drawn at random within the millisecond, so the history read's order among them is not defined (about one run
	 * in two read the cancelled revision's row after LISTING_ARCHIVED).
	 */
	@Test
	void archive_eachState_archivedRecordedHiddenOneEvent() throws Exception {
		Map<String, Drafting> listings = new LinkedHashMap<>();
		listings.put("UNPUBLISHED", listingInEffect());
		listings.put("PUBLISHED", liveListing());
		listings.put("PAUSED", paused());
		listings.put("URGENTLY_UNPUBLISHED", takenDownFrom("PUBLISHED"));
		Map<String, List<String>> revisions = Map.of("UNPUBLISHED", List.of("1 CANCELLED"), "PUBLISHED",
				List.of("1 LIVE"), "PAUSED", List.of("1 LIVE"), "URGENTLY_UNPUBLISHED", List.of("1 LIVE"));
		String archived = "LISTING_ARCHIVED - " + sale.userId();
		// sorted, as the added rows are compared
		Map<String, List<String>> addedHistory = Map.of("UNPUBLISHED", List.of(archived,
				"REVISION_CANCELLED_ON_ARCHIVE 1 " + sale.userId()), "PUBLISHED", List.of(archived), "PAUSED",
				List.of(archived), "URGENTLY_UNPUBLISHED", List.of(archived));
		for (Map.Entry<String, Drafting> entry : listings.entrySet()) {
			String state = entry.getKey();
			String listingId = entry.getValue().listingId();
			assertEquals(state, state(listingId), "the fixture");
			String code = publicCodeOf(listingId);
			if (state.equals("PUBLISHED")) {
				assertEquals(1, publicationRows(listingId), "the live row before");
				assertEquals(200, publicRead(code).status(), "visible before the archive");
			}
			long version = versionOf(listingId);
			clearListingEventRows(listingId);
			List<String> historyBefore = history(listingId);

			Result answer = archive(sale, listingId, archiveBody(version, "UNIT_LET", ARCHIVE_NOTE));

			assertEquals(200, answer.status(), answer.rawBody());
			assertEquals(List.of(listingId, "ARCHIVED", version + 1, true), List.of(
					answer.body().path("listingId").asString(), answer.body().path("state").asString(),
					answer.body().path("dataVersion").asLong(), answer.body().path("wentLiveRevisionNo").isNull()),
					state);
			assertEquals("ARCHIVED " + (version + 1), stateAndVersion(listingId), state);
			Map<String, Object> row = archiveRow(listingId);
			assertNotNull(row, state);
			assertEquals(List.of("UNIT_LET", ARCHIVE_NOTE, sale.userId(), state), List.of(row.get("reason_group"),
					row.get("note"), row.get("archived_by"), row.get("state_before")), state);
			assertNotNull(row.get("archived_at"), state);
			assertEquals(revisions.get(state), revisionStatuses(listingId), state);
			assertEquals(0, publicationRows(listingId), state);
			assertCode(404, "NOT_FOUND", publicRead(code));
			List<String> added = new ArrayList<>(history(listingId));
			historyBefore.forEach(added::remove);
			assertEquals(addedHistory.get(state), added.stream().sorted().toList(), state);
			assertEquals(List.of(eventRow(listingId)), listingEventRows(listingId), state);
		}
	}

	/** E06S9-D2: a SALES_MANAGER archives a listing whose assignee is another: archived, the manager the actor. */
	@Test
	void archive_managerOnAnotherListing_archived() throws Exception {
		String listingId = liveListing().listingId();

		ok(archive(manager, listingId, archiveBody(versionOf(listingId), "CREATED_IN_ERROR", null)));

		assertEquals(List.of("ARCHIVED", "CREATED_IN_ERROR", manager.userId()), List.of(state(listingId),
				archiveRow(listingId).get("reason_group"), archiveRow(listingId).get("archived_by")));
	}

	/**
	 * E06S9-D2, E06S8-D2: a standing E05 no longer returns reads as ended with no assignee: the SALE the one 404, a
	 * SALES_MANAGER 409 LISTING_ARCHIVED; nothing written.
	 */
	@Test
	void archive_noStanding_saleNotFoundManagerArchived() throws Exception {
		String listingId = liveListing().listingId();
		withoutStanding(listingId);
		ArchiveRows before = archiveRows(listingId);
		Map<String, Object> body = archiveBody(versionOf(listingId), "OTHER", null);

		assertNotFound(archive(sale, listingId, body));
		assertCode(409, "LISTING_ARCHIVED", archive(manager, listingId, body));
		assertNothingArchived(before, listingId);
	}

	/**
	 * Review Focus 1 (E06S9-D5): revision 2 waits Approved beside the Live revision 1: revision 2 cancelled, revision 1
	 * kept Live, its publication row deleted and the listing hidden.
	 */
	@Test
	void archive_liveWithApprovedWaiting_approvedCancelledLiveKeptHidden() throws Exception {
		String listingId = liveWithWaiting().listingId();
		String code = publicCodeOf(listingId);
		assertEquals(List.of("1 LIVE", "2 APPROVED"), revisionStatuses(listingId), "the fixture");

		ok(archive(sale, listingId, archiveBody(versionOf(listingId), "ADVERTISING_ENDED", ARCHIVE_NOTE)));

		assertAll(
				() -> assertEquals(List.of("1 LIVE", "2 CANCELLED"), revisionStatuses(listingId)),
				() -> assertEquals(0, publicationRows(listingId)),
				() -> assertCode(404, "NOT_FOUND", publicRead(code)));
	}

	/** Review Focus 2 (E06S9-D3): a note of ASCII and no-break spaces only is stored as no note; the read answers null. */
	@Test
	void archive_blankNote_storedWithoutNote() throws Exception {
		String listingId = liveListing().listingId();

		ok(archive(sale, listingId, archiveBody(versionOf(listingId), "OTHER", "  \u00A0 \t ")));

		assertAll(
				() -> assertNull(archiveRow(listingId).get("note")),
				() -> assertTrue(ok(archiveRead(manager, listingId)).body().path("note").isNull()));
	}

	/** Listing BR-3: a stale data version: 409 CONCURRENT_MODIFICATION, nothing written. */
	@Test
	void archive_staleVersion_concurrentNothingWritten() throws Exception {
		String listingId = liveListing().listingId();
		ArchiveRows before = archiveRows(listingId);

		assertCode(409, "CONCURRENT_MODIFICATION", archive(sale, listingId, archiveBody(versionOf(listingId) - 1, "OTHER",
				ARCHIVE_NOTE)));
		assertNothingArchived(before, listingId);
	}

	/** US-9 AC-5 (E06S9-D5): an urgently unpublished listing archived keeps its takedown open, unchanged. */
	@Test
	void archive_takenDown_takedownKeptOpen() throws Exception {
		String listingId = takenDownFrom("PUBLISHED").listingId();
		Map<String, Object> takedown = openTakedown(listingId);
		assertNotNull(takedown, "the fixture");

		ok(archive(manager, listingId, archiveBody(versionOf(listingId), "OTHER", ARCHIVE_NOTE)));

		assertAll(
				() -> assertEquals("ARCHIVED", state(listingId)),
				() -> assertEquals("URGENTLY_UNPUBLISHED", archiveRow(listingId).get("state_before")),
				() -> assertEquals(takedown, openTakedown(listingId)));
	}

	/**
	 * US-9 AC-3 (E06S9-D6): an archived listing takes no command, each 409 LISTING_ARCHIVED, a second archive included;
	 * its reads answer.
	 */
	@Test
	void archived_everyCommand_listingArchivedReadsAnswer() throws Exception {
		String listingId = liveListing().listingId();
		ok(archive(sale, listingId, archiveBody(versionOf(listingId), "UNIT_LET", null)));
		long version = versionOf(listingId);
		ArchiveRows before = archiveRows(listingId);

		Map<String, Result> commands = new LinkedHashMap<>();
		commands.put("start a revision", startRevision(sale, listingId, version));
		commands.put("record freshness", recordFreshness(sale, listingId, validRecord(version)));
		commands.put("put live", putLive(sale, listingId, "1", version));
		commands.put("pause", pause(sale, listingId, pauseBody(version, "OTHER", STOP_NOTE)));
		commands.put("resume", resume(sale, listingId, resumptionBody(version)));
		commands.put("take down", takeDown(manager, listingId, takedownBody(version, "COMPLAINT", TAKEDOWN_NOTE)));
		commands.put("reinstate", reinstate(reviewer, listingId, reinstatementBody(version, "Đưa lại")));
		commands.put("archive", archive(manager, listingId, archiveBody(version, "OTHER", null)));
		Map<String, Result> reads = new LinkedHashMap<>();
		reads.put("listing", getListing(manager, listingId));
		reads.put("revision", getRevision(manager, listingId, "1"));
		reads.put("publication", publication(manager, listingId));
		reads.put("stops", stops(manager, listingId));
		reads.put("archive", archiveRead(manager, listingId));

		Map<String, String> commandCodes = new LinkedHashMap<>();
		commands.forEach((name, answer) -> commandCodes.put(name, codeOf(answer)));
		Map<String, Integer> readStatuses = new LinkedHashMap<>();
		reads.forEach((name, answer) -> readStatuses.put(name, answer.status()));
		Map<String, String> expectedCodes = new LinkedHashMap<>();
		commands.keySet().forEach(name -> expectedCodes.put(name, "409 LISTING_ARCHIVED"));
		Map<String, Integer> expectedReads = new LinkedHashMap<>();
		reads.keySet().forEach(name -> expectedReads.put(name, 200));
		assertAll(
				() -> assertEquals(expectedCodes, commandCodes),
				() -> assertEquals(expectedReads, readStatuses),
				() -> assertNothingArchived(before, listingId));
	}

	/**
	 * ST-4: after a person's archive the assigned Sale creates a listing for the same agreement and unit: 201, a new code,
	 * its own Draft revision 1 and no revision, freshness or stop record of the old one.
	 */
	@Test
	void create_afterStoredArchive_newListingNoOldRecords() throws Exception {
		Drafting drafting = takenDownFrom("PUBLISHED");
		String old = drafting.listingId();
		ok(archive(sale, old, archiveBody(versionOf(old), "CREATED_IN_ERROR", null)));

		String created = newListing(sale, drafting.chain().agreementId());

		assertAll(
				() -> assertNotEquals(old, created),
				() -> assertNotEquals(publicCodeOf(old), publicCodeOf(created)),
				() -> assertEquals(List.of("1 DRAFT"), revisionStatuses(created)),
				() -> assertEquals(List.of("1 LIVE"), revisionStatuses(old), "the old listing's revisions its own"),
				() -> assertEquals(0, count("select count(*) from listing_freshness_records where listing_id = ?",
						created)),
				() -> assertEquals(List.of(), takedownRows(created)),
				() -> assertEquals(List.of(), pauseRows(created)),
				() -> assertNull(archiveRow(created)),
				() -> assertEquals("UNPUBLISHED", state(created)));
	}

	/** Listing BR-2, listing-publish BR-17 (E06S9-D3): the note in no log line, error body, history row or event. */
	@Test
	void archive_notes_neverInLogsErrorsHistoryOrEvents(CapturedOutput output) throws Exception {
		String listingId = liveListing().listingId();
		clearListingEventRows(listingId);
		List<Result> answers = new ArrayList<>();

		answers.add(archive(sale, listingId, archiveBody(versionOf(listingId) - 1, "OTHER", "Cũ " + MARKER)));
		answers.add(archive(sale, listingId, archiveBody(versionOf(listingId), "OTHER", MARKER + "a".repeat(4001))));
		answers.add(ok(archive(sale, listingId, archiveBody(versionOf(listingId), "OTHER", "Lưu trữ " + MARKER))));
		answers.add(archive(sale, listingId, archiveBody(versionOf(listingId), "OTHER", "Lần hai " + MARKER)));

		assertFalse(output.getAll().contains(MARKER), "a log line holds the note");
		for (Result answer : answers) {
			assertFalse(answer.rawBody().contains(MARKER), answer.rawBody());
		}
		List<String> history = jdbc.queryForList("select concat_ws(' ', id, listing_id, action, revision_no::text,"
				+ " actor_user_id, occurred_at::text) from listing_history where listing_id = ?", String.class, listingId);
		history.forEach(row -> assertFalse(row.contains(MARKER), row));
		List<String> payloads = jdbc.queryForList("select payload::text from outbox_events where aggregate_type ="
				+ " 'listing' and aggregate_id = ?", String.class, listingId);
		assertEquals(List.of("{\"listingId\": \"" + listingId + "\"}"), payloads);
	}

	private static void assertNotFound(Result answer) {
		assertCode(404, "NOT_FOUND", answer);
	}
}
