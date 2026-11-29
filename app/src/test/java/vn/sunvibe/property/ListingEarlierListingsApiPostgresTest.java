package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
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
 * The earlier-listings read over HTTP (listing-publish US-4 AC-2, BR-7; E06-S9 spec section 4.4, E06S9-D2, D10, D12;
 * ST-10, ST-15): reviewers and managers only; the earlier listings of the unit and mode with their effective state,
 * archive and takedowns; the property's other units' listings with an open, unhandled takedown; a listing of another
 * property and a handled takedown left out; an effective archive before it is stored; a later listing left out of an
 * archived listing's page; no id beyond the codes. The notes in no log line. Needs Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class ListingEarlierListingsApiPostgresTest extends ListingArchiveApiTestBase {

	private static final String MARKER = "MARKER-0000-EARLIER-NOTE";

	@Override
	String phonePrefix() {
		return "0888";
	}

	@Test
	void earlierListings_noToken_unauthorized() throws Exception {
		String listingId = liveListing().listingId();

		assertCode(401, "UNAUTHORIZED", earlierListings(null, listingId));
	}

	/** E06S9-D2 (BR-7): a SALE and a CUSTOMER 403, also with a malformed id. */
	@Test
	void earlierListings_saleOrCustomer_forbidden() throws Exception {
		String listingId = liveListing().listingId();

		assertCode(403, "FORBIDDEN", earlierListings(sale, listingId));
		assertCode(403, "FORBIDDEN", earlierListings(customer, listingId));
		assertCode(403, "FORBIDDEN", earlierListings(sale, "not-an-id"));
	}

	@Test
	void earlierListings_malformedOrUnknownId_oneNotFound() throws Exception {
		assertAll(
				() -> assertCode(404, "NOT_FOUND", earlierListings(manager, UNKNOWN)),
				() -> assertCode(404, "NOT_FOUND", earlierListings(manager, "not-an-id")));
	}

	/**
	 * ST-10, ST-15: an earlier listing urgently unpublished, reinstated, urgently unpublished again and archived by its
	 * Sale: its code, state, archive group and time, and its two takedowns newest first with group, note, time, actor's
	 * name, reinstated and handled; the notes in no log line.
	 */
	@Test
	void earlierListings_managerAndReviewer_unitHistoryWithTakedowns(CapturedOutput output) throws Exception {
		Drafting old = liveListing();
		String oldId = old.listingId();
		ok(takeDown(manager, oldId, takedownBody(versionOf(oldId), "COMPLAINT", "Lần một " + MARKER)));
		ok(reinstate(reviewer, oldId, reinstatementBody(versionOf(oldId), "Đưa lại")));
		ok(takeDown(manager, oldId, takedownBody(versionOf(oldId), "SUSPECTED_FRAUD", "Lần hai " + MARKER)));
		ok(archive(sale, oldId, archiveBody(versionOf(oldId), "UNIT_LET", null)));
		Instant archivedAt = ((Timestamp) archiveRow(oldId).get("archived_at")).toInstant();
		List<Map<String, Object>> takedowns = takedownRows(oldId);
		String listingId = newListing(sale, old.chain().agreementId());

		for (TestUser reader : List.of(manager, reviewer)) {
			JsonNode answer = ok(earlierListings(reader, listingId)).body();
			JsonNode entry = answer.path("earlier").path(0);
			assertEquals(Arrays.asList(1, false, publicCodeOf(oldId), null, "ARCHIVED", "UNIT_LET", archivedAt, 2, false),
					Arrays.asList(answer.path("earlier").size(), answer.path("hasMoreEarlier").asBoolean(),
							entry.path("code").asString(), entry.path("unitCode").isNull() ? null : "set",
							entry.path("state").asString(), entry.path("archive").path("reasonGroup").asString(),
							Instant.parse(entry.path("archive").path("archivedAt").asString()),
							entry.path("takedowns").size(), entry.path("moreTakedowns").asBoolean()),
					reader.userId());
			assertEquals(List.of(takedown(takedowns.get(1), false), takedown(takedowns.get(0), true)),
					List.of(takedownOf(entry.path("takedowns").path(0)), takedownOf(entry.path("takedowns").path(1))),
					reader.userId());
		}
		assertFalse(output.getAll().contains(MARKER), "a log line holds a note");
	}

	/**
	 * ST-10: a listing with an open takedown on another unit of the same property is listed with its unit code; one on a
	 * unit of another property and one whose takedown an approval handled are left out.
	 */
	@Test
	void earlierListings_otherUnitOfProperty_listedOtherPropertyAndHandledLeftOut() throws Exception {
		Drafting drafting = liveListing();
		String listingId = drafting.listingId();
		String unit = otherUnitOfProperty(drafting);
		String listed = listingBySql(unit);
		takedownBySql(listed, manager, "Khác căn " + MARKER);
		String handledUnit = otherUnitOfProperty(drafting);
		String handled = listingBySql(handledUnit);
		String handledTakedown = takedownBySql(handled, manager, "Đã xử lý");
		jdbc.update("insert into listing_takedown_handlings (takedown_id, listing_id, revision_no, note, handled_by,"
				+ " handled_at) values (?, ?, 1, 'Đã xác minh', ?, ?)", handledTakedown, listingId, reviewer.userId(),
				Timestamp.from(Instant.now()));
		String otherProperty = takenDownFrom("PUBLISHED").listingId();

		JsonNode answer = ok(earlierListings(manager, listingId)).body();

		List<String> codes = new ArrayList<>();
		answer.path("otherUnits").forEach(entry -> codes.add(entry.path("code").asString()));
		JsonNode entry = answer.path("otherUnits").path(0);
		assertAll(
				() -> assertEquals(List.of(publicCodeOf(listed)), codes),
				() -> assertFalse(codes.contains(publicCodeOf(handled))),
				() -> assertFalse(codes.contains(publicCodeOf(otherProperty))),
				() -> assertEquals(jdbc.queryForObject("select unit_code from units where id = ?", String.class, unit),
						entry.path("unitCode").asString()),
				() -> assertEquals("ARCHIVED", entry.path("state").asString(), "its agreement unknown to E05"),
				() -> assertTrue(entry.path("archive").isNull(), entry.toString()),
				() -> assertEquals(1, entry.path("takedowns").size()),
				() -> assertEquals(List.of("SERIOUS_DATA_ERROR", false, false), List.of(
						entry.path("takedowns").path(0).path("reasonGroup").asString(),
						entry.path("takedowns").path(0).path("reinstated").asBoolean(),
						entry.path("takedowns").path(0).path("markHandled").asBoolean())),
				() -> assertFalse(answer.path("hasMoreOtherUnits").asBoolean()));
	}

	/**
	 * A-2, ST-10: the old listing urgently unpublished, its agreement expired and a new one activated, no run: the new
	 * listing's read shows the old one archived with AGREEMENT_ENDED and no time, its takedown open.
	 */
	@Test
	void earlierListings_effectiveArchive_agreementEndedNoTime() throws Exception {
		Drafting old = takenDownFrom("PUBLISHED");
		withoutPendingAdvertisingRows(old.chain().unitId());
		expiredYesterday(old);
		String listingId = newListing(sale, newAgreementOnUnit(old));

		JsonNode entry = ok(earlierListings(reviewer, listingId)).body().path("earlier").path(0);

		assertEquals(Arrays.asList(publicCodeOf(old.listingId()), "ARCHIVED", "AGREEMENT_ENDED", true, 1, false),
				Arrays.asList(entry.path("code").asString(), entry.path("state").asString(),
						entry.path("archive").path("reasonGroup").asString(),
						entry.path("archive").path("archivedAt").isNull(), entry.path("takedowns").size(),
						entry.path("takedowns").path(0).path("reinstated").asBoolean()));
	}

	/** ST-10: on an archived listing's page, a listing of the unit and mode created after it is not earlier. */
	@Test
	void earlierListings_archivedListingPage_laterLeftOut() throws Exception {
		Drafting first = markedEarlier();
		String later = newListing(sale, first.chain().agreementId());

		JsonNode firstPage = ok(earlierListings(manager, first.listingId())).body();
		JsonNode laterPage = ok(earlierListings(manager, later)).body();

		assertAll(
				() -> assertEquals(0, firstPage.path("earlier").size(), firstPage.toString()),
				() -> assertEquals(publicCodeOf(first.listingId()), laterPage.path("earlier").path(0).path("code")
						.asString()));
	}

	/** Spec 4.4: no listing, user or agreement id in the answer; an entry's fields are the six of the contract. */
	@Test
	void earlierListings_answer_noIdBeyondCodes() throws Exception {
		Drafting old = markedEarlier();
		String listingId = newListing(sale, old.chain().agreementId());

		Result answer = ok(earlierListings(reviewer, listingId));

		List<String> names = new ArrayList<>();
		answer.body().path("earlier").path(0).properties().forEach(property -> names.add(property.getKey()));
		assertAll(
				() -> assertEquals(List.of("archive", "code", "moreTakedowns", "state", "takedowns", "unitCode"),
						names.stream().sorted().toList()),
				() -> assertFalse(answer.rawBody().contains(old.listingId())),
				() -> assertFalse(answer.rawBody().contains(listingId)),
				() -> assertFalse(answer.rawBody().contains(manager.userId())),
				() -> assertFalse(answer.rawBody().contains(sale.userId())),
				() -> assertFalse(answer.rawBody().contains(old.chain().agreementId())));
	}

	/** A takedown row as the answer shows it: group, note, time, actor's name, reinstated, handled. */
	private List<Object> takedown(Map<String, Object> row, boolean reinstated) {
		return Arrays.asList(row.get("reason_group"), row.get("note"),
				((Timestamp) row.get("taken_down_at")).toInstant(), displayNameOf(manager), reinstated, false);
	}

	private static List<Object> takedownOf(JsonNode takedown) {
		return Arrays.asList(takedown.path("reasonGroup").asString(), takedown.path("note").asString(),
				Instant.parse(takedown.path("takenDownAt").asString()), takedown.path("takenDownByName").asString(),
				takedown.path("reinstated").asBoolean(), takedown.path("markHandled").asBoolean());
	}
}
