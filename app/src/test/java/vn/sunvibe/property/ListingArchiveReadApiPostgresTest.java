package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * The archive read over HTTP (listing-publish US-9 AC-2, AC-3, listing BR-5; E06-S9 spec section 4.2, E06S9-D2, D12;
 * ST-18): the five roles of the listing read in its scope; each of the five answers of E06S9-D12 read by the assigned
 * SALE, a SALES_MANAGER and a LISTING_REVIEWER, the whole answer each time, its seven fields and no id; the note in no
 * log line. Needs Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class ListingArchiveReadApiPostgresTest extends ListingArchiveApiTestBase {

	private static final String MARKER = "MARKER-0000-ARCHIVE-READ";
	private static final List<String> FIELDS = List.of("archived", "archivedAt", "bySystem", "note", "reasonGroup",
			"stateBefore", "viewerMayArchive");

	@Override
	String phonePrefix() {
		return "0883";
	}

	@Test
	void archiveRead_noToken_unauthorized() throws Exception {
		String listingId = liveListing().listingId();

		assertCode(401, "UNAUTHORIZED", archiveRead(null, listingId));
	}

	@Test
	void archiveRead_customer_forbidden() throws Exception {
		String listingId = liveListing().listingId();

		assertCode(403, "FORBIDDEN", archiveRead(customer, listingId));
		assertCode(403, "FORBIDDEN", archiveRead(customer, "not-an-id"));
	}

	/** Listing BR-5: another SALE, an unknown and a malformed id: the one 404 body. */
	@Test
	void archiveRead_otherSaleUnknownOrMalformedId_oneNotFound() throws Exception {
		String listingId = liveListing().listingId();

		assertAll(
				() -> assertCode(404, "NOT_FOUND", archiveRead(otherSale, listingId)),
				() -> assertCode(404, "NOT_FOUND", archiveRead(sale, UNKNOWN)),
				() -> assertCode(404, "NOT_FOUND", archiveRead(sale, "not-an-id")));
	}

	/** Answer 1 of a person: group, note, stored time, bySystem false, the state left; the note in no log line. */
	@Test
	void archiveRead_personStored_eachReaderInScope(CapturedOutput output) throws Exception {
		String listingId = paused().listingId();
		String note = "Đã cho thuê " + MARKER;
		ok(archive(sale, listingId, archiveBody(versionOf(listingId), "UNIT_LET", note)));
		Instant stored = ((Timestamp) archiveRow(listingId).get("archived_at")).toInstant();

		for (TestUser reader : List.of(sale, manager, reviewer)) {
			JsonNode answer = read(reader, listingId);
			assertEquals(Arrays.asList(true, "UNIT_LET", note, stored, false, "PAUSED", false), fields(answer),
					reader.userId());
		}
		assertFalse(output.getAll().contains(MARKER), "a log line holds the note");
	}

	/**
	 * Answer 1 of the system, after the termination and E05's event: AGREEMENT_ENDED, bySystem, no note, the time of the
	 * write after the termination, the state left; the assigned SALE still reads it (E05's ended standing names them).
	 */
	@Test
	void archiveRead_systemStored_eachReaderAgreementEndedTimeOfWrite() throws Exception {
		Drafting drafting = liveListing();
		String listingId = drafting.listingId();
		Instant beforeTermination = Instant.now().truncatedTo(ChronoUnit.MICROS);
		terminated(drafting);
		signals.signalUnit(drafting.chain().unitId());
		Instant stored = ((Timestamp) archiveRow(listingId).get("archived_at")).toInstant();

		assertTrue(!stored.isBefore(beforeTermination), stored + " before " + beforeTermination);
		for (TestUser reader : List.of(sale, manager, reviewer)) {
			assertEquals(Arrays.asList(true, "AGREEMENT_ENDED", null, stored, true, "PUBLISHED", false),
					fields(read(reader, listingId)), reader.userId());
		}
	}

	/** Answer 2: stored archived without a record: archived, every other field null. */
	@Test
	void archiveRead_storedWithoutRecord_eachReaderArchivedNulls() throws Exception {
		String listingId = liveListing().listingId();
		archivedBySql(listingId);

		for (TestUser reader : List.of(sale, manager, reviewer)) {
			assertEquals(Arrays.asList(true, null, null, null, null, null, false), fields(read(reader, listingId)),
					reader.userId());
		}
	}

	/** Answer 3: terminated, no consumer call and no run: AGREEMENT_ENDED, bySystem, no time, no state left. */
	@Test
	void archiveRead_effectiveEnded_eachReaderAgreementEndedNoTime() throws Exception {
		Drafting drafting = liveListing();
		String listingId = drafting.listingId();
		terminated(drafting);

		for (TestUser reader : List.of(sale, manager, reviewer)) {
			assertEquals(Arrays.asList(true, "AGREEMENT_ENDED", null, null, true, null, false),
					fields(read(reader, listingId)), reader.userId());
		}
		assertEquals("PUBLISHED", state(listingId), "nothing stored");
	}

	/** Answer 4: no standing: archived with nulls for a manager and a reviewer; the SALE the one 404. */
	@Test
	void archiveRead_noStanding_managerAndReviewerNullsSaleNotFound() throws Exception {
		String listingId = liveListing().listingId();
		withoutStanding(listingId);

		for (TestUser reader : List.of(manager, reviewer)) {
			assertEquals(Arrays.asList(true, null, null, null, null, null, false), fields(read(reader, listingId)),
					reader.userId());
		}
		assertCode(404, "NOT_FOUND", archiveRead(sale, listingId));
	}

	/** Answer 5: not archived; viewerMayArchive true for the SALE and the manager, false for the reviewer. */
	@Test
	void archiveRead_unarchived_eachReaderViewerMayArchiveByRole() throws Exception {
		String listingId = liveListing().listingId();

		List<List<Object>> answers = new ArrayList<>();
		for (TestUser reader : List.of(sale, manager, reviewer)) {
			answers.add(fields(read(reader, listingId)));
		}

		assertEquals(List.of(Arrays.asList(false, null, null, null, null, null, true),
				Arrays.asList(false, null, null, null, null, null, true),
				Arrays.asList(false, null, null, null, null, null, false)), answers);
	}

	/** The reader's 200 answer, its seven fields asserted. */
	private JsonNode read(TestUser reader, String listingId) throws Exception {
		Result answer = archiveRead(reader, listingId);
		assertEquals(200, answer.status(), answer.rawBody());
		List<String> names = new ArrayList<>();
		answer.body().properties().forEach(entry -> names.add(entry.getKey()));
		assertEquals(FIELDS, names.stream().sorted().toList(), answer.rawBody());
		return answer.body();
	}

	/** archived, reasonGroup, note, archivedAt, bySystem, stateBefore, viewerMayArchive; a JSON null as null. */
	private static List<Object> fields(JsonNode answer) {
		assertNotNull(answer);
		return Arrays.asList(answer.path("archived").asBoolean(), text(answer, "reasonGroup"), text(answer, "note"),
				answer.path("archivedAt").isNull() ? null : Instant.parse(answer.path("archivedAt").asString()),
				answer.path("bySystem").isNull() ? null : answer.path("bySystem").asBoolean(),
				text(answer, "stateBefore"), answer.path("viewerMayArchive").asBoolean());
	}

	private static String text(JsonNode answer, String field) {
		return answer.path(field).isNull() ? null : answer.path(field).asString();
	}
}
