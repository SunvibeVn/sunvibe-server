package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * The takedown-mark read over HTTP (listing-publish US-1 AC-6, BR-7, BR-12; E06-S9 spec section 4.3, E06S9-D2, D10,
 * D12; ST-11, ST-15): the five roles of the listing read in its scope; the assigned Sale reads the count only, a manager
 * and a reviewer the details with the actor's name; an effective archive marks before it is stored; a takedown marks only
 * the listings of the unit and mode created after its listing. The note in no log line. Needs Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class ListingTakedownMarksApiPostgresTest extends ListingArchiveApiTestBase {

	private static final String MARKER = "MARKER-0000-TAKEDOWN-MARK";

	@Override
	String phonePrefix() {
		return "0887";
	}

	@Test
	void marks_noToken_unauthorized() throws Exception {
		String listingId = liveListing().listingId();

		assertCode(401, "UNAUTHORIZED", marks(null, listingId));
	}

	@Test
	void marks_customer_forbidden() throws Exception {
		String listingId = liveListing().listingId();

		assertCode(403, "FORBIDDEN", marks(customer, listingId));
		assertCode(403, "FORBIDDEN", marks(customer, "not-an-id"));
	}

	/** Listing BR-5: another SALE, an unknown and a malformed id: the one 404 body. */
	@Test
	void marks_otherSaleUnknownOrMalformedId_oneNotFound() throws Exception {
		String listingId = liveListing().listingId();

		assertAll(
				() -> assertCode(404, "NOT_FOUND", marks(otherSale, listingId)),
				() -> assertCode(404, "NOT_FOUND", marks(sale, UNKNOWN)),
				() -> assertCode(404, "NOT_FOUND", marks(sale, "not-an-id")));
	}

	/** US-1 AC-6, E06S9-D2: the assigned SALE reads the count only. */
	@Test
	void marks_assignedSale_countOnly() throws Exception {
		Drafting old = markedEarlier();
		String listingId = newListing(sale, old.chain().agreementId());

		JsonNode answer = ok(marks(sale, listingId)).body();

		assertEquals(List.of(1, false, 0), List.of(answer.path("count").asInt(), answer.path("detailsShown").asBoolean(),
				answer.path("marks").size()), answer.toString());
	}

	/** E06S9-D12, D13, ST-15: a manager and a reviewer read the mark's code, group, note, time and actor's name. */
	@Test
	void marks_managerAndReviewer_detailsWithName(CapturedOutput output) throws Exception {
		Drafting old = liveListing();
		String note = "Có khiếu nại " + MARKER;
		ok(takeDown(manager, old.listingId(), takedownBody(versionOf(old.listingId()), "COMPLAINT", note)));
		ok(archive(sale, old.listingId(), archiveBody(versionOf(old.listingId()), "OTHER", null)));
		Map<String, Object> takedown = takedownRows(old.listingId()).getFirst();
		String listingId = newListing(sale, old.chain().agreementId());

		for (TestUser reader : List.of(manager, reviewer)) {
			JsonNode answer = ok(marks(reader, listingId)).body();
			JsonNode mark = answer.path("marks").path(0);
			assertEquals(Arrays.asList(1, true, 1, publicCodeOf(old.listingId()), "COMPLAINT", note,
					((Timestamp) takedown.get("taken_down_at")).toInstant(), displayNameOf(manager)),
					Arrays.asList(answer.path("count").asInt(), answer.path("detailsShown").asBoolean(),
							answer.path("marks").size(), mark.path("listingCode").asString(),
							mark.path("reasonGroup").asString(), mark.path("note").asString(),
							Instant.parse(mark.path("takenDownAt").asString()), mark.path("takenDownByName").asString()),
					reader.userId());
		}
		assertFalse(output.getAll().contains(MARKER), "a log line holds the note");
	}

	@Test
	void marks_noMark_zero() throws Exception {
		String listingId = liveListing().listingId();

		JsonNode answer = ok(marks(manager, listingId)).body();

		assertEquals(List.of(0, true, 0), List.of(answer.path("count").asInt(), answer.path("detailsShown").asBoolean(),
				answer.path("marks").size()), answer.toString());
	}

	/**
	 * A-2, ST-10: the old listing urgently unpublished, its agreement expired and a new one activated on the unit, no run:
	 * the new listing counts the mark before any stored archive.
	 */
	@Test
	void marks_afterExpiryNewAgreement_countsBeforeStoredArchive() throws Exception {
		Drafting old = takenDownFrom("PUBLISHED");
		withoutPendingAdvertisingRows(old.chain().unitId());
		expiredYesterday(old);
		String newAgreement = newAgreementOnUnit(old);
		String listingId = newListing(sale, newAgreement);

		assertAll(
				() -> assertEquals("URGENTLY_UNPUBLISHED", state(old.listingId()), "no stored archive"),
				() -> assertEquals(1, ok(marks(manager, listingId)).body().path("count").asInt()));
	}

	/**
	 * ST-11 (BR-12): L1 archived while urgently unpublished, then L2 created and archived the same way, then L3: L1 reads
	 * 0 (L2 came after it, and its own takedown is never its mark), L2 reads 1 (L1's), L3 reads 2.
	 */
	@Test
	void marks_earlierListingsArchivedTakenDown_eachEarlierOnly() throws Exception {
		Drafting first = markedEarlier();
		String agreementId = first.chain().agreementId();
		String second = newListing(sale, agreementId);
		ok(takeDown(manager, second, takedownBody(versionOf(second), "SUSPECTED_FRAUD", TAKEDOWN_NOTE)));
		ok(archive(sale, second, archiveBody(versionOf(second), "OTHER", null)));
		String third = newListing(sale, agreementId);

		List<Integer> counts = List.of(ok(marks(manager, first.listingId())).body().path("count").asInt(),
				ok(marks(manager, second)).body().path("count").asInt(),
				ok(marks(manager, third)).body().path("count").asInt());

		assertEquals(List.of(0, 1, 2), counts);
		Result thirdAnswer = ok(marks(reviewer, third));
		assertEquals(List.of(publicCodeOf(first.listingId()), publicCodeOf(second)), List.of(
				thirdAnswer.body().path("marks").path(0).path("listingCode").asString(),
				thirdAnswer.body().path("marks").path(1).path("listingCode").asString()), "in taken-down order");
	}
}
