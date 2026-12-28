package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpRequest;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.usecase.intake.InventoryIntakeReadinessUseCase;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeUseCase;
import vn.sunvibe.property.core.domain.policy.intake.AddressNormalizer;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * A Sale records what the paper of a landlord without an account says (property-create paper-owner spec 4.4, 4.5, 6.2, 7.6),
 * with the switch on. Needs Docker.
 */
class LandlordEvidenceApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Giấy";
	private static final String OTHER_NAME = "Trần Văn Khác";

	@Autowired
	private InventoryIntakeReadinessUseCase readiness;

	@Autowired
	private UnitIntakeUseCase unitIntakes;

	@Override
	String phonePrefix() {
		return "0840";
	}

	private int evidences(String leadId) {
		return count("select count(*) from inventory_owner_proofs where lead_id = ? and party_id is not null", leadId);
	}

	private int events(String leadId) {
		return count("select count(*) from inventory_intake_events e join inventory_intakes i on i.id = e.intake_id where i.lead_id = ?"
				+ " and e.action = 'LANDLORD_EVIDENCE'", leadId);
	}

	/** Nothing but the attempt: no evidence of this phone, no record that has it, no event, and the row as it was. */
	private void assertOnlyTheAttempt(String leadId, String phone, Map<String, Object> rowBefore) {
		assertEquals(1, attempts(leadId));
		assertEquals(0, count("select count(*) from inventory_owner_proofs where typed_phone = ?", phone));
		assertEquals(List.of(), recordsWith(phone));
		assertEquals(0, events(leadId));
		assertEquals(rowBefore, intakeRow(leadId));
	}

	// ==================== the ordinary way (US-11 AC-1, AC-2) ====================

	@Test
	void record_waits_everyStepRefused() throws Exception {
		Passed passed = selectedHouse("Evidence Waits");
		String phone = recordPhone();

		JsonNode block = recorded(passed.leadId(), NAME, phone);

		assertEquals("AWAITING_OWNER", block.path("status").asString(), block.toString());
		assertEquals("PAPER", block.path("ownerPath").asString());
		assertEquals("NONE", block.path("ownerState").asString());
		assertEquals("NONE", block.path("ownerCheck").asString());
		assertEquals(versionOf(sale, passed.leadId()), block.path("version").asLong());
		Map<String, Object> stored = evidenceInForce(passed.leadId());
		Map<String, Object> party = recordsWith(phone).getFirst();
		assertEquals(party.get("id"), stored.get("party_id"));
		assertEquals(0, stored.get("party_stops"));
		assertEquals("REQUIRED", stored.get("owner_check"));
		assertEquals("TITLE_CERTIFICATE", stored.get("document_type"));
		assertEquals("2020-05-04", stored.get("document_date").toString());
		assertEquals("HS-2026-00012", stored.get("file_reference"));
		assertEquals(NAME, stored.get("name_on_document"));
		assertEquals(phone, stored.get("typed_phone"));
		assertEquals(sale.userId(), stored.get("recorded_by_user_id"));
		assertEquals(NAME, party.get("full_name"));
		assertEquals("ACTIVE", party.get("state"));
		assertNull(party.get("checked_at"));
		assertEquals(sale.userId(), party.get("created_by_user_id"));
		assertEquals(List.of("CREATED"), historyOf(party.get("id")));

		Map<String, Object> row = intakeRow(passed.leadId());
		assertRefused(409, "OWNER_PROOF_REQUIRED", search(sale, passed.leadId(), "propertyCode=WT-INT-000001"));
		assertRefused(409, "OWNER_PROOF_REQUIRED", createTarget(passed.leadId(), null));
		assertRefused(409, "OWNER_PROOF_REQUIRED", availability(passed.leadId(),
				List.of(availabilityItem(passed.spaceIds().getFirst(), "VACANT", today(), "Said so on the phone"))));
		assertRefused(409, "OWNER_PROOF_REQUIRED", preview(sale, passed.leadId()));
		assertRefused(409, "OWNER_PROOF_REQUIRED",
				complete(sale, passed.leadId(), versionOf(sale, passed.leadId()), "0".repeat(64)));
		assertEquals(row, intakeRow(passed.leadId()));
	}

	@Test
	void record_unknownFieldsAndFiles_400() throws Exception {
		Passed passed = selectedHouse("Evidence Unknown Field");
		String phone = recordPhone();
		for (String field : List.of("identityNumber", "documentPhoto", "file")) {
			Map<String, Object> body = evidence(NAME, phone, versionOf(sale, passed.leadId()));
			body.put(field, "079000000000");

			Result answer = record(sale, passed.leadId(), body);

			SurveyApiTestSupport.assertError(answer, 400, "VALIDATION_FAILED", field);
			assertFalse(answer.rawBody().contains("079000000000"), answer.rawBody());
		}
		HttpRequest file = api.request(sale, base(passed.leadId()) + "/landlord-evidence")
				.header("Content-Type", "multipart/form-data; boundary=paper")
				.PUT(HttpRequest.BodyPublishers.ofString("--paper\r\nContent-Disposition: form-data; name=\"file\";"
						+ " filename=\"paper.jpg\"\r\nContent-Type: image/jpeg\r\n\r\nx\r\n--paper--\r\n"))
				.build();
		assertEquals(415, api.send(file).status());

		assertEquals(0, attempts(passed.leadId()));
		assertEquals(0, evidences(passed.leadId()));
	}

	@Test
	void record_phoneForms_oneRecord() throws Exception {
		String phone = recordPhone();
		String local = "0" + phone.substring(3);
		List<String> forms = List.of(phone, local.substring(0, 4) + " " + local.substring(4, 7) + " " + local.substring(7),
				"+84 " + phone.substring(3, 6) + "-" + phone.substring(6, 9) + "-" + phone.substring(9),
				"(" + local.substring(0, 4) + ") " + local.substring(4));
		List<Object> records = new ArrayList<>();
		for (String form : forms) {
			Passed passed = selectedHouse("Evidence Phone Form");
			recorded(passed.leadId(), NAME, form);
			Map<String, Object> stored = evidenceInForce(passed.leadId());
			assertEquals(phone, stored.get("typed_phone"), form);
			records.add(stored.get("party_id"));
		}

		assertEquals(1, Set.copyOf(records).size(), records.toString());
		assertEquals(List.of("CREATED"), historyOf(records.getFirst()));
	}

	@Test
	void record_decomposedName_storedComposed() throws Exception {
		Passed passed = selectedHouse("Evidence Name Form");
		String phone = recordPhone();
		String decomposed = "  " + Normalizer.normalize(NAME, Normalizer.Form.NFD) + " ";
		assertNotEquals(NAME, decomposed.strip());

		recorded(passed.leadId(), decomposed, phone);

		assertEquals(NAME, evidenceInForce(passed.leadId()).get("name_on_document"));
		assertEquals(NAME, recordsWith(phone).getFirst().get("full_name"));
	}

	@Test
	void record_answer_noStore() throws Exception {
		Passed passed = selectedHouse("Evidence No Store");

		Result answer = record(passed.leadId(), NAME, recordPhone());
		Result refused = record(sale, passed.leadId(), evidence(NAME, recordPhone(), 0L));

		assertEquals(200, answer.status(), answer.rawBody());
		assertTrue(answer.header("Cache-Control").contains("no-store"), answer.header("Cache-Control"));
		assertRefused(409, "CONCURRENT_MODIFICATION", refused);
		assertTrue(refused.header("Cache-Control").contains("no-store"), refused.header("Cache-Control"));
	}

	@Test
	void record_writesOneEvent() throws Exception {
		Passed passed = selectedHouse("Evidence Event");
		int activities = count("select count(*) from owner_lead_activities where lead_id = ?", passed.leadId());

		recorded(passed.leadId(), NAME, recordPhone());

		assertEquals(List.of(sale.userId()), jdbc.queryForList("select actor_user_id from inventory_intake_events where intake_id = ?"
				+ " and action = 'LANDLORD_EVIDENCE'", String.class, intakeId(passed.leadId())));
		assertEquals(activities, count("select count(*) from owner_lead_activities where lead_id = ?", passed.leadId()));
		assertEquals(1, attempts(passed.leadId()));
	}

	// ==================== a number somebody else has (US-11 AC-4, BR-23) ====================

	private void assertSameAnswerAsNew(String knownPhone, String recordId) throws Exception {
		Passed first = selectedHouse("Evidence Number");
		Passed second = selectedHouse("Evidence Number");
		String storedName = (String) party(recordId).get("full_name");

		Result known = record(first.leadId(), NAME, knownPhone);
		Result fresh = record(second.leadId(), NAME, recordPhone());

		assertEquals(200, known.status(), known.rawBody());
		assertEquals(comparable(fresh, second), comparable(known, first));
		assertFalse(known.rawBody().contains(recordId), known.rawBody());
		assertFalse(known.rawBody().contains(storedName), known.rawBody());
		assertEquals(recordId, evidenceInForce(first.leadId()).get("party_id"));
		assertEquals(storedName, party(recordId).get("full_name"));
	}

	@Test
	void record_knownPhone_sameAnswerAsNew() throws Exception {
		String phone = recordPhone();

		assertSameAnswerAsNew(phone, paperOwners().record(phone));
	}

	@Test
	void record_pendingPhone_sameAnswerAsNew() throws Exception {
		String record = paperOwners().record(recordPhone());
		String pending = recordPhone();
		jdbc.update("update landlord_parties set pending_phone = ?, pending_phone_by_user_id = ?, recheck_since = ? where id = ?",
				pending, manager.userId(), Timestamp.from(Instant.now()), record);

		assertSameAnswerAsNew(pending, record);
	}

	@Test
	void record_typingError_correctsOwnRecord() throws Exception {
		Passed passed = selectedHouse("Evidence Typing Error");
		String wrong = recordPhone();
		String right = recordPhone();
		recorded(passed.leadId(), OTHER_NAME, wrong);
		Object record = evidenceInForce(passed.leadId()).get("party_id");

		recorded(passed.leadId(), NAME, right);

		assertEquals(record, evidenceInForce(passed.leadId()).get("party_id"));
		Map<String, Object> party = party(record);
		assertEquals(NAME, party.get("full_name"));
		assertEquals(right, party.get("phone"));
		assertNull(party.get("discarded_at"));
		assertEquals(List.of("CREATED", "NAME_OR_PHONE_CORRECTED"), historyOf(record));
		assertEquals(List.of(), recordsWith(wrong));
		assertEquals(2, evidences(passed.leadId()));
	}

	@Test
	void record_recordOfAnotherLead_isNotCorrected() throws Exception {
		Passed first = selectedHouse("Evidence Shared");
		Passed second = selectedHouse("Evidence Shared");
		String shared = recordPhone();
		recorded(first.leadId(), NAME, shared);
		recorded(second.leadId(), NAME, shared);
		Object record = evidenceInForce(first.leadId()).get("party_id");
		Map<String, Object> before = party(record);
		String phone = recordPhone();

		recorded(first.leadId(), OTHER_NAME, phone);

		assertEquals(before, party(record));
		assertEquals(record, evidenceInForce(second.leadId()).get("party_id"));
		assertEquals(recordsWith(phone).getFirst().get("id"), evidenceInForce(first.leadId()).get("party_id"));
	}

	/** Accepted once, the record is in use, also when that evidence is over: what a Sale types then never changes it. */
	@Test
	void record_recordInUse_isNotCorrected() throws Exception {
		Passed first = selectedHouse("Evidence In Use");
		String phone = recordPhone();
		recorded(first.leadId(), NAME, phone);
		String record = (String) evidenceInForce(first.leadId()).get("party_id");
		Passed second = selectedHouse("Evidence In Use");
		String accepted = paperOwners().accepted(intakeId(second.leadId()), record, Instant.now().minusSeconds(60));
		paperOwners().withdraw(accepted, Instant.now());
		Map<String, Object> before = party(record);
		String other = recordPhone();

		recorded(first.leadId(), OTHER_NAME, other);

		assertEquals(before, party(record));
		assertNotEquals(record, evidenceInForce(first.leadId()).get("party_id"));
	}

	@Test
	void record_again_oldRecordDiscarded_numberFree() throws Exception {
		Passed passed = selectedHouse("Evidence Again");
		String phone = recordPhone();
		String known = recordPhone();
		String knownRecord = paperOwners().record(known);
		recorded(passed.leadId(), NAME, phone);
		Object old = evidenceInForce(passed.leadId()).get("party_id");

		recorded(passed.leadId(), NAME, known);

		assertEquals(knownRecord, evidenceInForce(passed.leadId()).get("party_id"));
		assertNotNull(party(old).get("discarded_at"));
		assertEquals(phone, party(old).get("phone"));
		assertEquals(List.of("CREATED", "DISCARDED"), historyOf(old));
		assertEquals(sale.userId(), jdbc.queryForObject("select actor_user_id from landlord_party_history where party_id = ? and type ="
				+ " 'DISCARDED'", String.class, old));
		Passed other = selectedHouse("Evidence Again Too");
		recorded(other.leadId(), OTHER_NAME, phone);
		assertNotEquals(old, evidenceInForce(other.leadId()).get("party_id"));
		assertEquals(1, recordsWith(phone).size());
	}

	// ==================== refusals ====================

	/** Whose phone it is stays the same when that account is locked (BR-24). */
	@Test
	void record_staffPhone_400_logged() throws Exception {
		for (String status : List.of("ACTIVE", "LOCK")) {
			Passed passed = selectedHouse("Evidence Staff Phone");
			String phone = recordPhone();
			TestUser employee = staff("Evidence Employee", "SALE");
			jdbc.update("update users set phone_key = ?, user_status = ? where id = ?", phone, status, employee.userId());
			Map<String, Object> row = intakeRow(passed.leadId());

			Result answer = record(passed.leadId(), NAME, phone);

			SurveyApiTestSupport.assertError(answer, 400, "LANDLORD_CONTACT_NOT_ACCEPTED", "phone");
			assertFalse(answer.rawBody().contains(phone.substring(3)), answer.rawBody());
			assertOnlyTheAttempt(passed.leadId(), phone, row);
			Map<String, Object> refused = jdbc.queryForMap("select * from inventory_access_logs where lead_id = ? and action ="
					+ " 'LANDLORD_PHONE_REFUSED'", passed.leadId());
			assertEquals(sale.userId(), refused.get("user_id"));
			assertEquals(row.get("id"), refused.get("intake_id"));
			assertNull(refused.get("party_id"));
			assertFalse(refused.toString().contains(phone.substring(3)));
		}
	}

	@Test
	void record_staffAnswerMissing_400() throws Exception {
		Passed passed = selectedHouse("Evidence No Answer");
		String phone = recordPhone();
		Map<String, Object> row = intakeRow(passed.leadId());
		ports.staffContact(LandlordTestPorts.Mode.LEAVES_OUT);

		SurveyApiTestSupport.assertError(record(passed.leadId(), NAME, phone), 400, "LANDLORD_CONTACT_NOT_ACCEPTED", "phone");

		assertOnlyTheAttempt(passed.leadId(), phone, row);
		assertEquals(1, accessRows(passed.leadId(), "LANDLORD_PHONE_REFUSED"));
	}

	@Test
	void record_portThrows_storesOnlyTheAttempt() throws Exception {
		Passed passed = selectedHouse("Evidence Port Fails");
		String phone = recordPhone();
		Map<String, Object> row = intakeRow(passed.leadId());
		ports.staffContact(LandlordTestPorts.Mode.FAILS);

		assertEquals(500, record(passed.leadId(), NAME, phone).status());

		assertOnlyTheAttempt(passed.leadId(), phone, row);
		assertEquals(0, accessRows(passed.leadId(), "LANDLORD_PHONE_REFUSED"));
	}

	/** A result owned by this record, whose evidence was withdrawn since. */
	private Passed withdrawnPaperResult(String text, String record) throws Exception {
		Passed passed = house(unique(text));
		onAccountPath(() -> createdHouse(passed, owner()));
		String proof = paperOwners().paperResult(passed.leadId(), record, Instant.now().minusSeconds(3600));
		paperOwners().withdraw(proof, Instant.now());
		return passed;
	}

	@Test
	void record_otherLandlordThanResult_409_logged() throws Exception {
		String record = paperOwners().record(recordPhone());
		Passed passed = withdrawnPaperResult("Evidence Other Landlord", record);
		String known = recordPhone();
		String otherRecord = paperOwners().record(known);
		String fresh = recordPhone();
		Map<String, Object> row = intakeRow(passed.leadId());
		int evidences = evidences(passed.leadId());

		assertRefused(409, "LANDLORD_NOT_OF_RESULT", record(passed.leadId(), NAME, fresh));
		assertRefused(409, "LANDLORD_NOT_OF_RESULT", record(passed.leadId(), NAME, known));

		assertEquals(row, intakeRow(passed.leadId()));
		assertEquals(evidences, evidences(passed.leadId()));
		assertEquals(List.of(), recordsWith(fresh));
		assertEquals(List.of(record, record), jdbc.queryForList("select party_id from inventory_access_logs where lead_id = ? and"
				+ " action = 'LANDLORD_NOT_OF_RESULT'", String.class, passed.leadId()));
		assertEquals(0, count("select count(*) from inventory_owner_proofs where party_id = ?", otherRecord));
	}

	/** A manager corrects evidence that was accepted and still stands, on an open row and on a result (BR-29). */
	@Test
	void record_overAccepted_409() throws Exception {
		Passed open = selectedHouse("Evidence Accepted");
		String phone = recordPhone();
		String record = paperOwners().record(phone);
		String accepted = paperOwners().accepted(intakeId(open.leadId()), record, Instant.now().minusSeconds(60));

		assertRefused(409, "LANDLORD_ALREADY_CHECKED", record(open.leadId(), NAME, phone));

		assertEquals(accepted, evidenceInForce(open.leadId()).get("id"));
		Passed result = house(unique("Evidence Accepted Result"));
		onAccountPath(() -> createdHouse(result, owner()));
		String named = paperOwners().paperResult(result.leadId(), record, Instant.now().minusSeconds(60));
		assertRefused(409, "LANDLORD_ALREADY_CHECKED", record(result.leadId(), NAME, phone));
		assertEquals(named, evidenceInForce(result.leadId()).get("id"));
	}

	private static final Instant CALLED = Instant.now().minusSeconds(7200);
	private static final Instant STOPPED = CALLED.plusSeconds(3600);
	private static final Instant CALLED_AGAIN = STOPPED.plusSeconds(1800);

	/** Checked again after the home had stopped: this evidence stands, and only a restoration is missing. */
	@Test
	void record_overStanding_409() throws Exception {
		TwoLeads home = twoLeadsOneHome("Evidence Standing", CALLED);
		paperOwners().withdraw(home.secondProof(), STOPPED);
		String again = paperOwners().accepted(intakeId(home.first().leadId()), home.party(), CALLED_AGAIN);

		assertRefused(409, "LANDLORD_ALREADY_CHECKED", record(home.first().leadId(), NAME, home.phone()));

		assertEquals(again, evidenceInForce(home.first().leadId()).get("id"));
	}

	/** The other lead's withdrawal is over by its later check, so this result goes on with the evidence it names. */
	@Test
	void record_stopAlreadyEnded_409() throws Exception {
		TwoLeads home = twoLeadsOneHome("Evidence Stop Ended", CALLED);
		paperOwners().withdraw(home.secondProof(), STOPPED);
		paperOwners().accepted(intakeId(home.second().leadId()), home.party(), CALLED_AGAIN);

		assertRefused(409, "LANDLORD_ALREADY_CHECKED", record(home.first().leadId(), NAME, home.phone()));

		assertEquals(home.firstProof(), evidenceInForce(home.first().leadId()).get("id"));
	}

	/** While the other lead's withdrawal stands, this one may go first: new evidence, and the result names what it named. */
	@Test
	void record_behindAnothersStop_ok() throws Exception {
		TwoLeads home = twoLeadsOneHome("Evidence Behind A Stop", CALLED);
		paperOwners().withdraw(home.secondProof(), STOPPED);

		JsonNode block = recorded(home.first().leadId(), NAME, home.phone());

		assertEquals("COMPLETED", block.path("status").asString(), block.toString());
		assertEquals("CHECK_REQUIRED", block.path("paperOwner").path("state").asString());
		assertEquals(home.firstProof(), intakeRow(home.first().leadId()).get("proof_id"));
		assertEquals(home.party(), evidenceInForce(home.first().leadId()).get("party_id"));
		assertNotEquals(home.firstProof(), evidenceInForce(home.first().leadId()).get("id"));
	}

	/** Recorded again after evidence that died in each way: another home of the landlord goes on as before. */
	private String[] recordedAfterDeadProof() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String phone = recordPhone();
		String party = paper.record(phone);
		Passed another = house(unique("Evidence Another Home"));
		onAccountPath(() -> createdHouse(another, owner()));
		paper.paperResult(another.leadId(), party, CALLED);

		String cancelled = selectedHouse("Evidence After Cancel").leadId();
		paper.cancel(paper.accepted(intakeId(cancelled), party, CALLED), STOPPED);
		Passed survey = selectedHouse("Evidence After Survey");
		String surveyed = survey.leadId();
		paper.accepted(intakeId(surveyed), party, CALLED);
		fixture.requalify(leader, survey.checklistId(), "OTHER");
		selected(surveyed, fixture.revisit(leader, sale, surveyed, "WHOLE", "HOUSE", unique("Evidence After Survey"), "A1").spaceIds());
		String withdrawn = selectedHouse("Evidence After Withdrawal").leadId();
		paper.withdraw(paper.accepted(intakeId(withdrawn), party, CALLED), STOPPED);
		paper.withdrawalRecorded(intakeId(withdrawn), STOPPED);
		for (String lead : List.of(cancelled, surveyed, withdrawn)) {
			assertEquals("CHECK_REQUIRED", recorded(lead, NAME, phone).path("paperOwner").path("state").asString());
			assertEquals(party, partyOf(lead));
		}
		return new String[] {another.leadId(), cancelled, surveyed, withdrawn};
	}

	@Test
	void record_afterDeadProof_noPause() throws Exception {
		String another = recordedAfterDeadProof()[0];

		JsonNode block = blockOk(sale, another);

		assertEquals("USABLE", block.path("readiness").path("state").asString(), block.toString());
		assertEquals("CHECKED", block.path("paperOwner").path("state").asString());
	}

	@Test
	void record_afterDeadProof_noPause_forUnitsMatches() throws Exception {
		new UnitIntakeParity(unitIntakes, readiness, jdbc).check(recordedAfterDeadProof());
	}

	@Test
	void record_gateClosed_409() throws Exception {
		String phone = recordPhone();
		Passed onHold = selectedHouse("Evidence On Hold");
		hold(onHold.leadId());
		assertRefused(409, "INTAKE_GATE_FAILED", record(onHold.leadId(), NAME, phone));

		Passed closed = selectedHouse("Evidence Closed");
		Map<String, Object> body = evidence(NAME, phone, versionOf(sale, closed.leadId()));
		close(closed.leadId());
		assertRefused(409, "INTAKE_STATE", record(sale, closed.leadId(), body));

		String record = paperOwners().record(recordPhone());
		Passed result = withdrawnPaperResult("Evidence Closed Result", record);
		close(result.leadId());
		assertRefused(409, "INTAKE_GATE_FAILED", record(result.leadId(), NAME, (String) party(record).get("phone")));
		assertEquals(List.of(), recordsWith(phone));
	}

	@Test
	void record_noSelection_409() throws Exception {
		Passed passed = house(unique("Evidence No Selection"));
		String phone = recordPhone();

		assertRefused(409, "INTAKE_STATE", record(sale, passed.leadId(), evidence(NAME, phone, null)));

		assertEquals(1, attempts(passed.leadId()));
		assertEquals(List.of(), recordsWith(phone));
	}

	@Test
	void record_staleVersion_409() throws Exception {
		Passed passed = selectedHouse("Evidence Stale");
		String phone = recordPhone();
		Map<String, Object> row = intakeRow(passed.leadId());
		Long version = versionOf(sale, passed.leadId());

		assertRefused(409, "CONCURRENT_MODIFICATION", record(sale, passed.leadId(), evidence(NAME, phone, version + 1)));

		assertOnlyTheAttempt(passed.leadId(), phone, row);
		assertRefused(409, "CONCURRENT_MODIFICATION", record(sale, passed.leadId(), evidence(NAME, phone, null)));
		assertEquals(0, ports.staffContactCalls(), "a stale version is answered before anything about the phone");
	}

	/** Two clicks, or a request sent again after its answer was lost. */
	@Test
	void record_sentTwice_secondConflicts() throws Exception {
		Passed passed = selectedHouse("Evidence Twice");
		String phone = recordPhone();
		Map<String, Object> body = evidence(NAME, phone, versionOf(sale, passed.leadId()));
		SurveyApiTestSupport.ok(record(sale, passed.leadId(), body));
		Map<String, Object> stored = evidenceInForce(passed.leadId());

		assertRefused(409, "CONCURRENT_MODIFICATION", record(sale, passed.leadId(), body));

		assertEquals(1, evidences(passed.leadId()));
		assertEquals(stored, evidenceInForce(passed.leadId()));
		assertEquals(1, recordsWith(phone).size());
	}

	/** Ten in a day whoever asks, refused ones included; the next assignee of the lead has what is left. */
	@Test
	void record_limits_perLead() throws Exception {
		Passed passed = selectedHouse("Evidence Lead Limit");
		Map<String, Object> stale = evidence(NAME, recordPhone(), 0L);
		recorded(passed.leadId(), NAME, recordPhone());
		for (int i = 0; i < 4; i++) {
			assertRefused(409, "CONCURRENT_MODIFICATION", record(sale, passed.leadId(), stale));
		}
		fixture.checklists().reassign(leader, passed.leadId(), otherSale);
		for (int i = 0; i < 5; i++) {
			assertRefused(409, "CONCURRENT_MODIFICATION", record(otherSale, passed.leadId(), stale));
		}
		Map<String, Object> row = intakeRow(passed.leadId());

		Map<String, Object> right = evidence(NAME, recordPhone(), versionOf(otherSale, passed.leadId()));
		assertRefused(429, "LANDLORD_EVIDENCE_LIMIT", record(otherSale, passed.leadId(), right));

		assertEquals(10, attempts(passed.leadId()));
		assertEquals(row, intakeRow(passed.leadId()));
		jdbc.update("update inventory_access_logs set accessed_at = ? where lead_id = ? and user_id = ?",
				Timestamp.from(Instant.now().minusSeconds(24 * 3600 + 60)), passed.leadId(), sale.userId());
		SurveyApiTestSupport.ok(record(otherSale, passed.leadId(), right));
	}

	private void attemptsBefore(TestUser user, String leadId, int number) {
		for (int i = 0; i < number; i++) {
			jdbc.update("insert into inventory_access_logs (user_id, lead_id, action, accessed_at) values (?, ?,"
					+ " 'LANDLORD_EVIDENCE_TRIED', ?)", user.userId(), leadId, Timestamp.from(Instant.now().minusSeconds(1800)));
		}
	}

	@Test
	void record_limits_perUser() throws Exception {
		Passed first = selectedHouse("Evidence User Limit");
		Passed second = selectedHouse("Evidence User Limit");
		Passed elsewhere = house(unique("Evidence User Limit Elsewhere"));
		attemptsBefore(sale, elsewhere.leadId(), 29);

		recorded(first.leadId(), NAME, recordPhone());

		assertRefused(429, "LANDLORD_EVIDENCE_LIMIT", record(second.leadId(), NAME, recordPhone()));
		assertEquals(0, attempts(second.leadId()));
		assertEquals(0, evidences(second.leadId()));
	}

	@Test
	void record_limits_overLimitLooksUpNothing() throws Exception {
		Passed passed = selectedHouse("Evidence Over Limit");
		attemptsBefore(sale, passed.leadId(), 10);

		Result refusal = record(passed.leadId(), NAME, recordPhone());

		assertRefused(429, "LANDLORD_EVIDENCE_LIMIT", refusal);
		// The contract declares no such header here (OpenApiDeclarationsTest)
		assertNull(refusal.header("Retry-After"));

		assertEquals(0, ports.staffContactCalls());
		assertEquals(10, attempts(passed.leadId()));
	}

	/** The row of a refusal is written after the command: when it fails, the caller still gets the refusal. */
	@Test
	void record_refusalLogFails_sameRefusal() throws Exception {
		Passed passed = selectedHouse("Evidence Log Fails");
		String phone = recordPhone();
		Map<String, Object> row = intakeRow(passed.leadId());
		ports.staffContact(LandlordTestPorts.Mode.LEAVES_OUT);
		jdbc.execute("create function fail_landlord_access_log() returns trigger language plpgsql as"
				+ " $$ begin raise exception 'Test double: the access log insert failed.'; end $$");
		jdbc.execute("create trigger fail_landlord_access_log before insert on inventory_access_logs for each row"
				+ " when (new.action = 'LANDLORD_PHONE_REFUSED') execute function fail_landlord_access_log()");
		Result answer;
		try {
			answer = record(passed.leadId(), NAME, phone);
		} finally {
			jdbc.execute("drop trigger fail_landlord_access_log on inventory_access_logs");
			jdbc.execute("drop function fail_landlord_access_log()");
		}

		SurveyApiTestSupport.assertError(answer, 400, "LANDLORD_CONTACT_NOT_ACCEPTED", "phone");
		assertOnlyTheAttempt(passed.leadId(), phone, row);
		assertEquals(0, accessRows(passed.leadId(), "LANDLORD_PHONE_REFUSED"));
	}

	@Test
	void record_numberLockHeld_409() throws Exception {
		Passed passed = selectedHouse("Evidence Number Held");
		String phone = recordPhone();
		Map<String, Object> row = intakeRow(passed.leadId());

		try (Hold hold = numberHeld(phone)) {
			assertRefused(409, "CONCURRENT_MODIFICATION", record(passed.leadId(), NAME, phone));
		}

		assertOnlyTheAttempt(passed.leadId(), phone, row);
		recorded(passed.leadId(), NAME, phone);
	}

	// ==================== from an account (E-28, spec 4.8) ====================

	private static void assertWaitsOnPaper(JsonNode block) {
		assertEquals("AWAITING_OWNER", block.path("status").asString(), block.toString());
		assertEquals("PAPER", block.path("ownerPath").asString(), block.toString());
		assertEquals("NONE", block.path("ownerState").asString(), block.toString());
	}

	@Test
	void record_overAccountRequest_endsIt() throws Exception {
		Passed passed = selectedHouse("Evidence Over Request");
		TestUser owner = owner();
		Issued issued = onAccountPath(() -> issued(passed.leadId(), address(owner)));

		assertWaitsOnPaper(recorded(passed.leadId(), NAME, recordPhone()));

		Object evidence = evidenceInForce(passed.leadId()).get("id");
		assertNotEquals(204, confirm(owner, issued.requestId(), issued.code(), passwordOf(owner), STATEMENT).status());
		Map<String, Object> request = jdbc.queryForMap("select voided_at, display_snapshot from inventory_owner_requests where id = ?",
				issued.requestId());
		assertNotNull(request.get("voided_at"));
		assertNull(request.get("display_snapshot"));
		assertEquals(evidence, evidenceInForce(passed.leadId()).get("id"));
		assertWaitsOnPaper(blockOk(sale, passed.leadId()));
	}

	/** Confirmed, checked, with a target and the availability of the day: all of that stood on the account's word. */
	private Passed readyOnAccount(String address, TestUser owner) throws Exception {
		Passed passed = house(address);
		onAccountPath(() -> checked(passed, owner));
		SurveyApiTestSupport.ok(createTarget(passed.leadId(), null));
		available(passed.leadId(), passed.spaceIds(), "VACANT");
		return passed;
	}

	@Test
	void record_overAccountConfirmation_endsIt() throws Exception {
		Passed passed = readyOnAccount(unique("Evidence Over Confirmation"), owner());
		String account = proofIdOf(passed.leadId());

		JsonNode block = recorded(passed.leadId(), NAME, recordPhone());

		assertWaitsOnPaper(block);
		assertTrue(block.path("target").isNull(), block.toString());
		assertEquals(0, block.path("availability").size(), block.toString());
		Map<String, Object> ended = jdbc.queryForMap("select voided_at, withdrawn_at from inventory_owner_proofs where id = ?", account);
		assertNotNull(ended.get("voided_at"));
		assertNull(ended.get("withdrawn_at"));
		assertRefused(409, "OWNER_PATH_CLOSED", requestOwner(sale, passed.leadId(), "nobody@example.com", versionOf(sale, passed.leadId())));
	}

	@Test
	void record_overOpenCase_closesIt() throws Exception {
		String address = unique("Evidence Over Case");
		Passed passed = readyOnAccount(address, owner());
		String hash = previewOk(passed.leadId()).path("previewHash").asString();
		String holder = owner().userId();
		ownership(property(holder, WARD, "Phường Paper", address, "HOUSE", AddressNormalizer.normalize(address)), holder);
		assertRefused(409, "INTAKE_DUPLICATE_CHECK", complete(sale, passed.leadId(), versionOf(sale, passed.leadId()), hash));
		assertEquals("CASE_OPEN", blockOk(sale, passed.leadId()).path("status").asString());

		JsonNode block = recorded(passed.leadId(), NAME, recordPhone());

		assertWaitsOnPaper(block);
		assertEquals("NONE", block.path("caseState").asString(), block.toString());
		assertEquals(List.of("CLOSED"), jdbc.queryForList("select status from inventory_duplicate_cases where intake_id = ?",
				String.class, intakeId(passed.leadId())));
	}

	/** PS-55: an account request that ran out would read as DRAFT; the evidence waits all the same. */
	@Test
	void record_afterExpiredRequest_waits() throws Exception {
		Passed passed = selectedHouse("Evidence After Expiry");
		Issued issued = onAccountPath(() -> issued(passed.leadId(), "nobody@example.com"));
		jdbc.update("update inventory_owner_requests set created_at = ?, expires_at = ? where id = ?",
				Timestamp.from(Instant.now().minusSeconds(9 * 86_400)), Timestamp.from(Instant.now().minusSeconds(2 * 86_400)),
				issued.requestId());
		assertEquals("DRAFT", blockOk(sale, passed.leadId()).path("status").asString());

		assertWaitsOnPaper(recorded(passed.leadId(), NAME, recordPhone()));

		assertWaitsOnPaper(blockOk(sale, passed.leadId()));
	}

	/** Only a restoration changes the proof a result names (spec 4.4). */
	@Test
	void record_onPaperResult_rowStaysCompleted() throws Exception {
		String phone = recordPhone();
		String record = paperOwners().record(phone);
		Passed passed = withdrawnPaperResult("Evidence On Result", record);
		Object named = intakeRow(passed.leadId()).get("proof_id");

		JsonNode block = recorded(passed.leadId(), NAME, phone);

		assertEquals("COMPLETED", block.path("status").asString(), block.toString());
		assertEquals("SUSPENDED", block.path("readiness").path("state").asString(), block.toString());
		assertEquals(named, intakeRow(passed.leadId()).get("proof_id"));
		Map<String, Object> stored = evidenceInForce(passed.leadId());
		assertNotEquals(named, stored.get("id"));
		assertEquals(record, stored.get("party_id"));
		assertEquals("REQUIRED", stored.get("owner_check"));
	}

	@Test
	void record_userOwnedResult_409() throws Exception {
		Passed passed = house(unique("Evidence User Result"));
		onAccountPath(() -> createdHouse(passed, owner()));
		String phone = recordPhone();
		Map<String, Object> row = intakeRow(passed.leadId());

		assertRefused(409, "OWNER_PATH_CLOSED", record(passed.leadId(), NAME, phone));

		assertOnlyTheAttempt(passed.leadId(), phone, row);
	}

	// ==================== a new selection (spec 4.2) ====================

	private Passed twoParts(String text) throws Exception {
		Passed passed = fixture.parts(leader, sale, "WHOLE_BUILDING", unique(text), "P101", "P102");
		selected(passed.leadId(), List.of(passed.spaceIds().getFirst()));
		return passed;
	}

	/** The record is discarded with the Sale who chose anew, and another lead takes the number for a record of its own. */
	private void assertDiscardedAndFree(Object record, String phone) throws Exception {
		assertNotNull(party(record).get("discarded_at"));
		assertEquals(List.of("CREATED", "DISCARDED"), historyOf(record));
		Passed other = selectedHouse("Evidence Freed Number");
		recorded(other.leadId(), OTHER_NAME, phone);
		assertNotEquals(record, evidenceInForce(other.leadId()).get("party_id"));
	}

	@Test
	void newSelection_discardsUnusedRecord() throws Exception {
		Passed passed = twoParts("Evidence Reselect");
		String phone = recordPhone();
		recorded(passed.leadId(), NAME, phone);
		Object record = evidenceInForce(passed.leadId()).get("party_id");

		JsonNode block = selected(passed.leadId(), List.of(passed.spaceIds().getLast()));

		assertEquals("DRAFT", block.path("status").asString(), block.toString());
		assertDiscardedAndFree(record, phone);
	}

	/** The old row dies with its survey: the first selection after the new one ends it and starts another row. */
	@Test
	void newSurveyThenSelection_discardsUnusedRecord() throws Exception {
		Passed passed = selectedHouse("Evidence Resurvey");
		String phone = recordPhone();
		recorded(passed.leadId(), NAME, phone);
		Object record = evidenceInForce(passed.leadId()).get("party_id");
		String oldRow = intakeId(passed.leadId());
		fixture.requalify(leader, passed.checklistId(), "OTHER");
		Passed again = fixture.revisit(leader, sale, passed.leadId(), "WHOLE", "HOUSE", unique("Evidence Resurveyed"), "A1");

		selected(again.leadId(), again.spaceIds());

		assertNotEquals(oldRow, intakeId(again.leadId()));
		assertDiscardedAndFree(record, phone);
	}

	@Test
	void newSelection_keepsRecordOfOtherEvidence() throws Exception {
		Passed passed = twoParts("Evidence Reselect Shared");
		Passed other = selectedHouse("Evidence Reselect Other");
		String phone = recordPhone();
		recorded(passed.leadId(), NAME, phone);
		recorded(other.leadId(), NAME, phone);
		Object record = evidenceInForce(other.leadId()).get("party_id");
		Map<String, Object> before = party(record);

		selected(passed.leadId(), List.of(passed.spaceIds().getLast()));

		assertEquals(before, party(record));
		assertEquals(record, evidenceInForce(other.leadId()).get("party_id"));
	}

	@Test
	void sameSelection_keepsEvidence() throws Exception {
		Passed passed = twoParts("Evidence Same Selection");
		recorded(passed.leadId(), NAME, recordPhone());
		Map<String, Object> evidence = evidenceInForce(passed.leadId());
		Map<String, Object> before = party(evidence.get("party_id"));

		JsonNode block = selected(passed.leadId(), List.of(passed.spaceIds().getFirst()));

		assertWaitsOnPaper(block);
		assertEquals(evidence, evidenceInForce(passed.leadId()));
		assertEquals(before, party(evidence.get("party_id")));
	}

	// ==================== the switch goes off ====================

	@Test
	void record_toggledOff_asksNothing() throws Exception {
		Passed passed = selectedHouse("Evidence Toggled Off");
		String phone = recordPhone();
		Map<String, Object> row = intakeRow(passed.leadId());
		ports.paperPath(false);

		assertRefused(409, "OWNER_PATH_CLOSED", record(passed.leadId(), NAME, phone));

		assertOnlyTheAttempt(passed.leadId(), phone, row);
		assertEquals(0, ports.staffContactCalls());
	}
}
