package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;

/**
 * What an assignee reads about evidence on paper, in the block and at {@code GET /landlord} (property-create paper-owner spec
 * 5.3; US-11 AC-4, BR-27). States that no command of this release reaches are written by the fixture. Needs Docker.
 */
class LandlordReadApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Đọc";
	/** The name of a record the fixture makes. */
	private static final String STORED_NAME = "Record Holder";

	@Override
	String phonePrefix() {
		return "0842";
	}

	/** Refused by the manager, as the command of the check leaves it. */
	private void refused(Object proofId, String reason) {
		Timestamp now = Timestamp.from(Instant.now());
		jdbc.update("update inventory_owner_proofs set owner_check = 'REFUSED', refusal_reason = ?, voided_at = ?, lead_sent_by ="
						+ " 'NOT_ASKED', owner_check_by_user_id = ?, owner_check_basis = 'The checker noted this', owner_check_at = ?"
						+ " where id = ?", reason, now, manager.userId(), now, proofId);
	}

	/** The fixture's accepted evidence was recorded an hour ago, so what the lead has by now goes back a day. */
	private void recordedADayEarlier(String leadId) {
		jdbc.update("update inventory_owner_proofs set recorded_at = recorded_at - interval '1 day' where lead_id = ?", leadId);
	}

	/** The block and the read tell the same state. */
	private void assertState(String state, String leadId) throws Exception {
		JsonNode paperOwner = blockOk(sale, leadId).path("paperOwner");
		assertEquals(state, paperOwner.path("state").asString(), paperOwner.toString());
		assertEquals(state, landlordOk(sale, leadId).path("state").asString());
	}

	private static String text(JsonNode node, String field) {
		assertTrue(node.has(field), node.toString());
		return node.path(field).isNull() ? null : node.path(field).asString();
	}

	private static void assertValues(JsonNode landlord, String fullName, String phone, String documentType, String documentDate,
			String fileReference) {
		assertEquals(fullName, text(landlord, "fullName"), landlord.toString());
		assertEquals(phone, text(landlord, "phone"), landlord.toString());
		assertEquals(documentType, text(landlord, "documentType"), landlord.toString());
		assertEquals(documentDate, text(landlord, "documentDate"), landlord.toString());
		assertEquals(fileReference, text(landlord, "fileReference"), landlord.toString());
	}

	@Test
	void landlord_noEvidence_none() throws Exception {
		Passed passed = selectedHouse("Read No Evidence");

		Result answer = landlord(sale, passed.leadId());

		assertEquals(200, answer.status(), answer.rawBody());
		assertTrue(answer.header("Cache-Control").contains("no-store"), answer.header("Cache-Control"));
		Set<String> fields = new TreeSet<>(AcquisitionApiTestSupport.fieldNames(answer.body()));
		assertEquals(Set.of("state", "refusalReason", "fullName", "phone", "documentType", "documentDate", "fileReference"), fields);
		assertEquals("NONE", answer.body().path("state").asString());
		assertValues(answer.body(), null, null, null, null, null);
		JsonNode paperOwner = blockOk(sale, passed.leadId()).path("paperOwner");
		assertEquals(Set.of("state", "refusalReason", "documentType", "documentDate"), new TreeSet<>(AcquisitionApiTestSupport.fieldNames(paperOwner)));
		assertEquals("NONE", paperOwner.path("state").asString());
		assertTrue(paperOwner.path("documentType").isNull());
	}

	/** Each line of the table of 5.3 on one lead, in the order a lead can meet them. */
	@Test
	void assigneeStates_onePerRow() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed passed = selectedHouse("Read States");
		String lead = passed.leadId();
		assertState("NONE", lead);

		recorded(lead, NAME, recordPhone());
		assertState("CHECK_REQUIRED", lead);
		Object waiting = evidenceInForce(lead).get("id");
		String unchecked = (String) evidenceInForce(lead).get("party_id");
		paper.stopAll(unchecked);
		assertState("CHECK_REQUIRED", lead);
		paper.active(unchecked);
		paper.recheck(unchecked, Instant.now());
		assertState("CHECK_REQUIRED", lead);
		refused(waiting, "DOCUMENT_MISMATCH");
		assertState("REFUSED", lead);
		assertEquals("DOCUMENT_MISMATCH", landlordOk(sale, lead).path("refusalReason").asString());

		String record = paper.record(recordPhone());
		recordedADayEarlier(lead);
		String accepted = paper.accepted(intakeId(lead), record, Instant.now());
		assertState("CHECKED", lead);
		paper.recheck(record, Instant.now());
		assertState("RECHECK_REQUIRED", lead);
		paper.stopAll(record);
		assertState("STOPPED", lead);
		paper.active(record);
		paper.recheck(record, null);
		assertState("PROPERTY_PAUSED", lead);
		paper.withdraw(accepted, Instant.now());
		assertState("WITHDRAWN", lead);

		String waitingAgain = paper.waiting(intakeId(lead), record);
		paper.withdraw(waitingAgain, Instant.now());
		assertState("WITHDRAWN", lead);
		recordedADayEarlier(lead);
		String cancelled = paper.accepted(intakeId(lead), record, Instant.now());
		assertState("CHECKED", lead);
		paper.cancel(cancelled, Instant.now());
		assertState("NONE", lead);
		String replaced = paper.waiting(intakeId(lead), record);
		jdbc.update("update inventory_owner_proofs set voided_at = ? where id = ?", Timestamp.from(Instant.now()), replaced);
		assertState("NONE", lead);
	}

	@Test
	void state_ofAResult_followsItsRow() throws Exception {
		Passed passed = house(unique("Read Result"));
		onAccountPath(() -> createdHouse(passed, owner()));
		String record = paperOwners().record(recordPhone());
		String proof = paperOwners().paperResult(passed.leadId(), record, Instant.now().minusSeconds(60));

		assertState("CHECKED", passed.leadId());
		paperOwners().withdraw(proof, Instant.now());
		assertState("WITHDRAWN", passed.leadId());
		paperOwners().waiting(intakeId(passed.leadId()), record);
		assertState("CHECK_REQUIRED", passed.leadId());
	}

	@Test
	void state_refusedOnAnEarlierRow_isNone() throws Exception {
		Passed passed = selectedHouse("Read Earlier Row");
		String phone = recordPhone();
		recorded(passed.leadId(), NAME, phone);
		refused(evidenceInForce(passed.leadId()).get("id"), "OTHER_PERSON");
		assertState("REFUSED", passed.leadId());

		fixture.requalify(leader, passed.checklistId(), "OTHER");
		assertState("NONE", passed.leadId());
		Passed again = fixture.revisit(leader, sale, passed.leadId(), "WHOLE", "HOUSE", unique("Read Later Row"), "A1");
		selected(again.leadId(), again.spaceIds());

		assertState("NONE", again.leadId());
		assertTrue(blockOk(sale, again.leadId()).path("paperOwner").path("documentType").isNull());
		JsonNode landlord = landlordOk(sale, again.leadId());
		assertTrue(landlord.path("refusalReason").isNull(), landlord.toString());
		assertValues(landlord, NAME, phone, "TITLE_CERTIFICATE", "2020-05-04", "HS-2026-00012");
	}

	/** New, known, stopped or in recheck: the Sale of the lead reads the same bytes but for the lead's own values. */
	@Test
	void sameLandlord_twoLeads_byteForByte() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String known = recordPhone();
		paper.record(known);
		String stopped = recordPhone();
		paper.stopAll(paper.record(stopped));
		String rechecked = recordPhone();
		paper.recheck(paper.record(rechecked), Instant.now());
		List<List<Object>> answers = new ArrayList<>();
		for (String phone : List.of(recordPhone(), known, stopped, rechecked)) {
			Passed passed = selectedHouse("Read Same");
			Result command = record(passed.leadId(), NAME, phone);
			assertEquals(200, command.status(), command.rawBody());
			List<Object> read = new ArrayList<>();
			for (Result answer : List.of(command, block(sale, passed.leadId()), landlord(sale, passed.leadId()))) {
				assertFalse(answer.rawBody().contains(STORED_NAME), answer.rawBody());
				List<Object> comparable = new ArrayList<>(comparable(answer, passed));
				comparable.set(2, comparable.get(2).toString().replace(phone, "PHONE"));
				read.add(comparable);
			}
			answers.add(read);
		}

		for (List<Object> other : answers) {
			assertEquals(answers.getFirst(), other);
		}
	}

	/** Before the acceptance a manager who sees the lead reads no more than the Sale (PL-18). */
	@Test
	void landlord_showsOnlyWhatWasTyped() throws Exception {
		Passed passed = selectedHouse("Read Typed");
		String phone = recordPhone();
		paperOwners().record(phone);
		recorded(passed.leadId(), NAME, phone);

		for (TestUser reader : List.of(sale, leader, manager, admin)) {
			JsonNode landlord = landlordOk(reader, passed.leadId());
			assertEquals("CHECK_REQUIRED", landlord.path("state").asString());
			assertValues(landlord, NAME, phone, "TITLE_CERTIFICATE", "2020-05-04", "HS-2026-00012");
		}
	}

	@Test
	void landlord_afterAcceptance_showsStored() throws Exception {
		Passed passed = selectedHouse("Read Stored");
		String phone = recordPhone();
		String record = paperOwners().record(phone);
		String proof = paperOwners().accepted(intakeId(passed.leadId()), record, Instant.now());

		JsonNode accepted = landlordOk(sale, passed.leadId());
		assertEquals(STORED_NAME, accepted.path("fullName").asString());
		assertEquals(phone, accepted.path("phone").asString());
		assertEquals("CHECKED", accepted.path("state").asString());

		paperOwners().withdraw(proof, Instant.now());
		JsonNode withdrawn = landlordOk(sale, passed.leadId());
		assertEquals("WITHDRAWN", withdrawn.path("state").asString());
		assertTrue(withdrawn.path("fullName").isNull(), withdrawn.toString());
		assertTrue(withdrawn.path("phone").isNull(), withdrawn.toString());
		assertEquals("2020-05-04", withdrawn.path("documentDate").asString());
	}

	/** Accepted on an earlier intake of the lead: the new intake proves nothing yet, so nothing stored is shown. */
	@Test
	void landlord_earlierIntakeAccepted_showsNothingStored() throws Exception {
		Passed passed = selectedHouse("Read Earlier Accepted");
		String phone = recordPhone();
		String record = paperOwners().record(phone);
		paperOwners().accepted(intakeId(passed.leadId()), record, Instant.now());
		fixture.requalify(leader, passed.checklistId(), "OTHER");
		Passed again = fixture.revisit(leader, sale, passed.leadId(), "WHOLE", "HOUSE", unique("Read Earlier Again"), "A1");

		for (boolean selected : List.of(false, true)) {
			if (selected) {
				selected(again.leadId(), again.spaceIds());
			}
			JsonNode landlord = landlordOk(sale, again.leadId());
			assertEquals("NONE", landlord.path("state").asString());
			assertTrue(landlord.path("fullName").isNull(), landlord.toString());
			assertTrue(landlord.path("phone").isNull(), landlord.toString());
		}
		recorded(again.leadId(), NAME, phone);
		assertValues(landlordOk(sale, again.leadId()), NAME, phone, "TITLE_CERTIFICATE", "2020-05-04", "HS-2026-00012");
	}

	/** BR-28: the Sale reads the reason, which asks for the phone again, and never the checker's note. */
	@Test
	void phoneOutdated_reasonShown() throws Exception {
		Passed passed = selectedHouse("Read Outdated");
		String phone = recordPhone();
		recorded(passed.leadId(), NAME, phone);
		refused(evidenceInForce(passed.leadId()).get("id"), "PHONE_OUTDATED");

		Result block = block(sale, passed.leadId());
		Result landlord = landlord(sale, passed.leadId());

		assertEquals("PHONE_OUTDATED", block.body().path("paperOwner").path("refusalReason").asString());
		assertEquals("PHONE_OUTDATED", landlord.body().path("refusalReason").asString());
		assertValues(landlord.body(), NAME, phone, "TITLE_CERTIFICATE", "2020-05-04", "HS-2026-00012");
		for (Result answer : List.of(block, landlord)) {
			assertFalse(answer.rawBody().contains("The checker noted this"), answer.rawBody());
		}
	}

	/** The block names nobody, at any state. */
	@Test
	void block_paperOwner_namesNobody() throws Exception {
		Passed passed = selectedHouse("Read Block");
		String phone = recordPhone();
		String record = paperOwners().record(phone);

		recorded(passed.leadId(), NAME, phone);
		Map<String, Object> evidence = evidenceInForce(passed.leadId());
		String waiting = block(sale, passed.leadId()).rawBody();
		recordedADayEarlier(passed.leadId());
		paperOwners().accepted(intakeId(passed.leadId()), record, Instant.now());
		assertState("CHECKED", passed.leadId());
		String accepted = block(sale, passed.leadId()).rawBody();

		for (String body : List.of(waiting, accepted)) {
			for (Object value : List.of(NAME, STORED_NAME, phone.substring(3), record, evidence.get("id"), "HS-2026-00012")) {
				assertFalse(body.contains(value.toString()), value + " in " + body);
			}
		}
	}
}
