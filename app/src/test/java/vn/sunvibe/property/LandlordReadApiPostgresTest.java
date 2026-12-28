package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * What an assignee reads about evidence on paper, in the block and at {@code GET /landlord} (property-create paper-owner spec
 * 5.3; US-11 AC-4, BR-27). States that no command of this release reaches are written by the fixture. Needs Docker.
 */
class LandlordReadApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Đọc";
	/** The name of a record the fixture makes. */
	private static final String STORED_NAME = "Record Holder";
	private static final Instant CHANGED = Instant.parse("2026-12-20T03:00:00Z");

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

	/** The evidence of the lead's row, withdrawn by staff, with the row that their command leaves. */
	private void withdrawnByStaff(String proofId, String leadId, Instant at) {
		paperOwners().withdraw(proofId, at);
		paperOwners().withdrawalRecorded(intakeId(leadId), at);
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
		assertEquals(Set.of("state", "refusalReason", "fullName", "phone", "documentType", "documentDate", "fileReference", "managed"), fields);
		assertTrue(answer.body().path("managed").isNull(), answer.rawBody());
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
		withdrawnByStaff(accepted, lead, Instant.now());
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
		withdrawnByStaff(proof, passed.leadId(), Instant.now());
		assertState("WITHDRAWN", passed.leadId());
		paperOwners().waiting(intakeId(passed.leadId()), record);
		assertState("CHECK_REQUIRED", passed.leadId());
	}

	/** What pauses a lead's work behind a call, and the one case in which a result goes on with the evidence it names. */
	@Test
	void state_propertyPaused_eachRoad() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Instant called = Instant.now().minusSeconds(7200);
		Instant stopped = called.plusSeconds(3600);
		TwoLeads home = twoLeadsOneHome("Read Paused", called);
		String first = home.first().leadId();
		Passed linking = house(home.street());
		selected(linking.leadId(), linking.spaceIds());
		paper.accepted(intakeId(linking.leadId()), home.party(), called.plusSeconds(600));
		readyToLink(linking, home.home());
		for (String lead : List.of(first, linking.leadId())) {
			assertState("CHECKED", lead);
		}

		withdrawnByStaff(home.secondProof(), home.second().leadId(), stopped);
		assertState("PROPERTY_PAUSED", first);
		assertState("PROPERTY_PAUSED", linking.leadId());
		assertState("WITHDRAWN", home.second().leadId());

		paper.accepted(intakeId(home.second().leadId()), home.party(), stopped.plusSeconds(600));
		assertState("CHECKED", first);
		assertState("PROPERTY_PAUSED", linking.leadId());
		assertState("CHECKED", home.second().leadId());

		paper.accepted(intakeId(first), home.party(), called.plusSeconds(1200));
		assertState("PROPERTY_PAUSED", first);
		paper.accepted(intakeId(first), home.party(), stopped.plusSeconds(1200));
		assertState("CHECKED", first);

		paper.stopAll(home.party());
		assertState("STOPPED", first);
		paper.active(home.party());
		assertState("PROPERTY_PAUSED", first);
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

		withdrawnByStaff(proof, passed.leadId(), Instant.now());
		JsonNode withdrawn = landlordOk(sale, passed.leadId());
		assertEquals("WITHDRAWN", withdrawn.path("state").asString());
		assertTrue(withdrawn.path("fullName").isNull(), withdrawn.toString());
		assertTrue(withdrawn.path("phone").isNull(), withdrawn.toString());
		assertEquals("2020-05-04", withdrawn.path("documentDate").asString());
	}

	/**
	 * The answer that another lead's withdrawal of the home leaves on this lead, byte for byte: a missing name would tell the
	 * assignee what the state does not.
	 */
	@Test
	void landlord_resultStoppedByAccount_showsNameAndPhone() throws Exception {
		Passed passed = house(unique("Read Stopped By An Account"));
		String lead = passed.leadId();
		TestUser account = owner();
		Issued issued = onAccountPath(() -> proved(passed, account));
		String phone = recordPhone();
		recorded(lead, NAME, phone);
		accepted(manager, lead);
		readyToComplete(passed);
		String home = completed(lead).path("propertyId").asString();
		Passed another = house(streetOf(home));
		acceptedEvidence(another, NAME, phone);
		readyToLink(another, home);
		completed(another.leadId());
		homeWithdrawn(sale, another.leadId());
		assertState("PROPERTY_PAUSED", lead);
		Result paused = landlord(sale, lead);
		assertValues(paused.body(), NAME, phone, "TITLE_CERTIFICATE", "2020-05-04", "HS-2026-00012");
		returned(another.leadId(), NAME, phone);
		assertState("CHECKED", lead);

		assertEquals(204, withdraw(account, issued.requestId(), passwordOf(account)).status());

		assertEquals(paused.rawBody(), landlord(sale, lead).rawBody());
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

	// ==================== what a manager reads (spec 5.1, PL-18) ====================

	/** Accepted evidence of a record, its document as the fixture writes it. */
	private record Accepted(String leadId, String record, String phone, String proofId) {
	}

	private Accepted accepted(String text) throws Exception {
		String lead = selectedHouse(text).leadId();
		String phone = recordPhone();
		String record = paperOwners().record(phone);
		return new Accepted(lead, record, phone, paperOwners().accepted(intakeId(lead), record, Instant.now()));
	}

	/** Reads as an assignee: the values of the Sale's own answer, and nothing about the record. */
	private void assertReadsAsSale(TestUser reader, String leadId, String... proofId) throws Exception {
		Result answer = proofId.length == 0 ? landlord(reader, leadId) : landlord(reader, leadId, proofId[0]);
		assertEquals(200, answer.status(), answer.rawBody());
		assertTrue(answer.body().path("managed").isNull(), answer.rawBody());
		assertEquals(landlordOk(sale, leadId), answer.body());
	}

	@Test
	void landlord_managerAfterAcceptance_seesTheRecord() throws Exception {
		Accepted accepted = accepted("Read Managed");
		String pending = recordPhone();
		jdbc.update("update landlord_parties set recheck_since = ?, pending_name = 'Pending Holder', pending_phone = ?,"
				+ " pending_name_by_user_id = ?, pending_phone_by_user_id = ?, version = 7 where id = ?", Timestamp.from(CHANGED), pending,
				admin.userId(), admin.userId(), accepted.record());

		for (TestUser reader : List.of(leader, manager, admin)) {
			JsonNode landlord = landlordOk(reader, accepted.leadId());
			assertEquals(STORED_NAME, landlord.path("fullName").asString());
			assertEquals(accepted.phone(), landlord.path("phone").asString());
			assertEquals("RECHECK_REQUIRED", landlord.path("state").asString());
			assertEquals("2020-05-04", landlord.path("documentDate").asString());
			JsonNode managed = landlord.path("managed");
			assertEquals(Set.of("proofId", "landlordVersion", "recordState", "recheckSince", "pendingName", "pendingPhone",
					"affectedProperties", "stops", "withdrawals", "change", "release", "otherLandlords"),
					new TreeSet<>(AcquisitionApiTestSupport.fieldNames(managed)));
			assertEquals(accepted.proofId(), managed.path("proofId").asString());
			assertEquals(7, managed.path("landlordVersion").asLong());
			assertEquals("ACTIVE", managed.path("recordState").asString());
			assertEquals(CHANGED, Instant.parse(managed.path("recheckSince").asString()));
			assertEquals("Pending Holder", managed.path("pendingName").asString());
			assertEquals(pending, managed.path("pendingPhone").asString());
		}
		assertReadsAsSale(sale, accepted.leadId());
	}

	/** The managers' answer about this evidence, whole: the file reference is that of the fixture. */
	private JsonNode managedBody(Accepted accepted, String state, String phone, long version, String recheckSince, String pendingName,
			String pendingPhone) {
		String body = """
				{"state":STATE,"refusalReason":null,"fullName":"Record Holder","phone":PHONE,"documentType":"TITLE_CERTIFICATE",
				"documentDate":"2020-05-04","fileReference":REFERENCE,"managed":{"proofId":PROOF,"landlordVersion":VERSION,
				"recordState":"ACTIVE","recheckSince":SINCE,"pendingName":NAME_WAITS,"pendingPhone":NUMBER_WAITS,
				"affectedProperties":0,"stops":{"total":0,"newest":[]},"withdrawals":{"total":0,"newest":[]}}}""";
		return api.json().readTree(body.replace("STATE", quoted(state)).replace("PHONE", quoted(phone))
				.replace("REFERENCE", quoted((String) proofRow(accepted.proofId()).get("file_reference")))
				.replace("PROOF", quoted(accepted.proofId())).replace("VERSION", Long.toString(version))
				.replace("SINCE", quoted(recheckSince)).replace("NAME_WAITS", quoted(pendingName))
				.replace("NUMBER_WAITS", quoted(pendingPhone)));
	}

	private static String quoted(String valueOrNull) {
		return valueOrNull == null ? "null" : '"' + valueOrNull + '"';
	}

	/** Pin (property-create paper-owner): every key and value but those that later join, for a record at rest, in recheck and released. */
	@Test
	void landlord_managed_wholeBody() throws Exception {
		Accepted active = accepted("Read Whole Active");
		Accepted rechecked = accepted("Read Whole Recheck");
		String pending = recordPhone();
		jdbc.update("update landlord_parties set recheck_since = ?, pending_name = 'Pending Holder', pending_phone = ?,"
				+ " pending_name_by_user_id = ?, pending_phone_by_user_id = ?, version = 3 where id = ?", Timestamp.from(CHANGED), pending,
				admin.userId(), admin.userId(), rechecked.record());
		Accepted released = accepted("Read Whole Released");
		paperOwners().recheck(released.record(), CHANGED);
		paperOwners().phone(released.record(), null);

		Map<Accepted, JsonNode> bodies = Map.of(active, managedBody(active, "CHECKED", active.phone(), 0, null, null, null),
				rechecked, managedBody(rechecked, "RECHECK_REQUIRED", rechecked.phone(), 3, "2026-12-20T03:00:00Z", "Pending Holder",
						pending),
				released, managedBody(released, "RECHECK_REQUIRED", null, 0, "2026-12-20T03:00:00Z", null, null));

		for (Map.Entry<Accepted, JsonNode> expected : bodies.entrySet()) {
			for (TestUser reader : List.of(leader, manager, admin)) {
				ObjectNode answer = (ObjectNode) landlordOk(reader, expected.getKey().leadId());
				((ObjectNode) answer.path("managed")).remove(List.of("change", "release", "otherLandlords"));
				assertEquals(expected.getValue(), answer);
			}
		}
	}

	// ==================== who could still check (spec 4.6, 5.2) ====================

	/** Checkers and leads that would be left after a change, then after a release. */
	private List<Integer> left(TestUser reader, String leadId) throws Exception {
		JsonNode managed = landlordOk(reader, leadId).path("managed");
		List<Integer> numbers = new ArrayList<>();
		for (String command : List.of("change", "release")) {
			for (String field : List.of("checkersLeft", "leadNumbersLeft")) {
				numbers.add(managed.path(command).path(field).asInt(-1));
			}
		}
		return numbers;
	}

	private void assertCheckersLeft(int expected, String leadId) throws Exception {
		List<Integer> numbers = left(manager, leadId);
		assertEquals(List.of(expected, expected), List.of(numbers.get(0), numbers.get(2)));
	}

	private void assertNumbersLeft(int afterChange, int afterRelease, String leadId) throws Exception {
		List<Integer> numbers = left(manager, leadId);
		assertEquals(List.of(afterChange, afterRelease), List.of(numbers.get(1), numbers.get(3)));
	}

	/** Other classes have managers of their own in this database, so the test counts from what it finds. */
	@Test
	void landlord_whoCanStillCheck_numbers() throws Exception {
		Accepted accepted = accepted("Read Left");
		String lead = accepted.leadId();
		int others = left(manager, lead).get(0);
		assertTrue(others >= 1, "the admin");
		assertCheckersLeft(others, lead);
		assertEquals(others, left(admin, lead).get(0), "whoever asks would be the one who changes it");

		TestUser first = staff("Read Left First", "SALES_MANAGER");
		TestUser second = staff("Read Left Second", "ADMIN");
		TestUser third = staff("Read Left Third", "SALES_MANAGER");
		staff("Read Left Leader", "SALE_LEADER");
		assertCheckersLeft(others + 3, lead);
		workedOn(lead, first);
		assertCheckersLeft(others + 2, lead);

		String elsewhere = selectedHouse("Read Left Elsewhere").leadId();
		workedOn(elsewhere, second);
		String waiting = paperOwners().waiting(intakeId(elsewhere), accepted.record());
		assertCheckersLeft(others + 2, lead);
		recordedBy(waiting, third);
		assertCheckersLeft(others + 1, lead);
		String mistaken = paperOwners().accepted(intakeId(elsewhere), accepted.record(), Instant.now());
		assertCheckersLeft(others + 1, lead);
		paperOwners().cancel(mistaken, Instant.now());
		assertCheckersLeft(others + 1, lead);

		jdbc.update("update landlord_parties set phone_by_user_id = ? where id = ?", third.userId(), accepted.record());
		assertEquals(List.of(others, others + 1), List.of(left(manager, lead).get(0), left(manager, lead).get(2)),
				"a release takes the phone and who typed it");
		ports.visitor(LandlordTestPorts.Mode.LEAVES_OUT);
		assertCheckersLeft(0, lead);
	}

	/** Leads whose own phone could still be called for a check; what is unknown is none. */
	@Test
	void landlord_whoCanStillCheck_leadNumbers() throws Exception {
		Accepted accepted = accepted("Read Numbers");
		String lead = accepted.leadId();
		assertNumbersLeft(1, 1, lead);
		String second = selectedHouse("Read Numbers Second").leadId();
		String ofSecond = paperOwners().accepted(intakeId(second), accepted.record(), Instant.now());
		assertNumbersLeft(2, 2, lead);

		jdbc.update("update owner_leads set phone_normalized = ? where id = ?", accepted.phone(), second);
		assertNumbersLeft(2, 1, lead);
		paperOwners().recheck(accepted.record(), CHANGED);
		assertNumbersLeft(0, 0, lead);
		jdbc.update("update inventory_owner_proofs set owner_check_at = ? where id = ?", Timestamp.from(CHANGED.minusSeconds(1)),
				ofSecond);
		assertNumbersLeft(1, 0, lead);
		paperOwners().recheck(accepted.record(), null);
		ports.leadPhone(LandlordTestPorts.Mode.LEAVES_OUT);
		assertNumbersLeft(0, 0, lead);
		ports.leadPhone(LandlordTestPorts.Mode.REAL);

		jdbc.update("insert into landlord_party_history (id, party_id, type, actor_user_id, lead_id, occurred_at) values (?, ?,"
				+ " 'LEAD_PHONE_DROPPED', ?, ?, ?)", (long) SEQUENCE.incrementAndGet(), accepted.record(), admin.userId(), lead,
				Timestamp.from(CHANGED));
		assertNumbersLeft(1, 0, lead);
		String third = selectedHouse("Read Numbers Third").leadId();
		String ofThird = paperOwners().accepted(intakeId(third), accepted.record(), Instant.now());
		assertNumbersLeft(2, 1, lead);
		jdbc.update("update inventory_owner_proofs set lead_sent_by = 'STAFF' where id = ?", ofThird);
		assertNumbersLeft(1, 0, lead);
		paperOwners().cancel(ofSecond, Instant.now());
		assertNumbersLeft(0, 0, lead);
	}

	@Test
	void landlord_whoCanStillCheck_staffPhone() throws Exception {
		Accepted accepted = accepted("Read Numbers Staff");
		assertNumbersLeft(1, 1, accepted.leadId());

		becomesStaffPhone("+84" + survey.phone(accepted.leadId()).substring(1));

		assertNumbersLeft(0, 0, accepted.leadId());
	}

	/** A SALE_LEADER changes no contact, and a landlord without a phone has none to release. */
	@Test
	void landlord_whoCanStillCheck_managersOnly() throws Exception {
		Accepted accepted = accepted("Read Left Roles");
		ports.reset();
		JsonNode ofLeader = landlordOk(leader, accepted.leadId()).path("managed");
		assertTrue(ofLeader.has("change") && ofLeader.path("change").isNull(), ofLeader.toString());
		assertTrue(ofLeader.has("release") && ofLeader.path("release").isNull(), ofLeader.toString());
		assertEquals(0, ports.calls(), "nothing is asked for them");

		paperOwners().recheck(accepted.record(), CHANGED);
		paperOwners().phone(accepted.record(), null);
		for (TestUser reader : List.of(manager, admin)) {
			JsonNode managed = landlordOk(reader, accepted.leadId()).path("managed");
			assertEquals(Set.of("checkersLeft", "leadNumbersLeft"),
					new TreeSet<>(AcquisitionApiTestSupport.fieldNames(managed.path("change"))));
			assertTrue(managed.has("release") && managed.path("release").isNull(), managed.toString());
		}
	}

	/** An answer without the numbers would be read as "nobody left", so the read ends; who needs none reads on. */
	@Test
	void landlord_checkersPortThrows_readEnds() throws Exception {
		Accepted accepted = accepted("Read Left Fails");
		ports.checker(LandlordTestPorts.Mode.FAILS);

		assertRefused(500, "INTERNAL_ERROR", landlord(manager, accepted.leadId()));

		assertEquals(accepted.proofId(), landlordOk(leader, accepted.leadId()).path("managed").path("proofId").asString());
	}

	/** What was recorded on the lead, and what was said about the landlord on any lead; the assignee sees none of it. */
	@Test
	void landlord_managed_stopsAndWithdrawals() throws Exception {
		Accepted accepted = accepted("Read Managed Stops");
		String elsewhere = selectedHouse("Read Managed Stops Elsewhere").leadId();
		Passed home = house(unique("Read Managed Stops Home"));
		onAccountPath(() -> createdHouse(home, owner()));
		paperOwners().paperResult(home.leadId(), accepted.record(), Instant.now());
		Instant first = Instant.now().minusSeconds(3600).truncatedTo(ChronoUnit.MILLIS);
		paperOwners().stopAll(accepted.record(), elsewhere, first);
		paperOwners().stopAll(accepted.record(), accepted.leadId(), first.plusSeconds(60));
		paperOwners().withdrawalRecorded(intakeId(accepted.leadId()), first.plusSeconds(120));
		paperOwners().withdrawalRecorded(intakeId(elsewhere), first.plusSeconds(180));

		JsonNode managed = landlordOk(leader, accepted.leadId()).path("managed");

		assertEquals(1, managed.path("affectedProperties").asInt());
		assertEquals("STOPPED", managed.path("recordState").asString());
		assertEntries(managed.path("stops"), first.plusSeconds(60), first);
		assertEntries(managed.path("withdrawals"), first.plusSeconds(120));
		assertReadsAsSale(sale, accepted.leadId());
	}

	/** Recorded at these times, the latest first, by the manager after a call of the landlord. */
	private void assertEntries(JsonNode entries, Instant... times) {
		assertEquals(times.length, entries.path("total").asInt());
		List<Instant> shown = new ArrayList<>();
		for (JsonNode entry : entries.path("newest")) {
			shown.add(Instant.parse(entry.path("recordedAt").asString()));
			assertEquals(Set.of("toldOn", "channel", "informant", "recordedAt", "recordedByName"),
					new TreeSet<>(AcquisitionApiTestSupport.fieldNames(entry)));
			assertEquals("2026-12-20", entry.path("toldOn").asString());
			assertEquals("PHONE_CALL", entry.path("channel").asString());
			assertEquals("LANDLORD", entry.path("informant").asString());
			assertFalse(entry.path("recordedByName").asString().isBlank());
		}
		assertEquals(List.of(times), shown);
	}

	/** Where else the landlord has a lead is not told: a stop names the day and who recorded it. */
	@Test
	void landlord_stops_nameNoLead() throws Exception {
		Accepted accepted = accepted("Read Stops No Lead");
		Accepted other = accepted("Read Stops Other Lead");
		jdbc.update("update inventory_owner_proofs set party_id = ? where id = ?", accepted.record(), other.proofId());
		everyHomeStopped(leader, other.leadId(), other.proofId());

		Result answer = landlord(manager, accepted.leadId());

		SurveyApiTestSupport.ok(answer);
		assertEquals(1, answer.body().path("managed").path("stops").path("total").asInt());
		assertEquals(0, answer.body().path("managed").path("withdrawals").path("total").asInt(-1));
		for (String hidden : List.of(other.leadId(), other.proofId(), intakeId(other.leadId()), leader.userId())) {
			assertFalse(answer.rawBody().contains(hidden), hidden);
		}
	}

	@Test
	void landlord_managerBeforeAcceptance_sameAsSale() throws Exception {
		String lead = selectedHouse("Read Managed Before").leadId();
		String phone = recordPhone();
		paperOwners().record(phone);
		recorded(lead, NAME, phone);

		assertReadsAsSale(manager, lead);
		refused(evidenceInForce(lead).get("id"), "OTHER");
		assertReadsAsSale(manager, lead);
		assertReadsAsSale(admin, selectedHouse("Read Managed Nothing").leadId());
	}

	/** The narrower view wins (PL-18): a leader who works the lead learns no more than any other Sale. */
	@Test
	void landlord_leaderWhoIsAssignee_readsAsSale() throws Exception {
		Accepted older = accepted("Read Managed Assignee");
		String newer = paperOwners().accepted(intakeId(older.leadId()), paperOwners().record(recordPhone()), Instant.now());
		assertEquals(newer, landlordOk(leader, older.leadId()).path("managed").path("proofId").asString());
		Result sales = landlord(sale, older.leadId());

		fixture.checklists().reassign(leader, older.leadId(), leader);

		for (Result answer : List.of(landlord(leader, older.leadId()), landlord(leader, older.leadId(), older.proofId()),
				landlord(leader, older.leadId(), UNKNOWN_ID))) {
			assertEquals(200, answer.status(), answer.rawBody());
			assertEquals(sales.body(), answer.body());
		}
	}

	/** Somebody who recorded the lead's latest evidence and handed the lead on reads as they did before. */
	@Test
	void landlord_leaderWhoRecordedLast_readsAsSale() throws Exception {
		Accepted accepted = accepted("Read Managed Recorder");
		TestUser recorder = staff("Read Recorder", "SALE_LEADER", "SALES_MANAGER");
		assertEquals(accepted.proofId(), landlordOk(recorder, accepted.leadId()).path("managed").path("proofId").asString());

		recordedBy(accepted.proofId(), recorder);
		assertReadsAsSale(recorder, accepted.leadId());
		assertReadsAsSale(recorder, accepted.leadId(), accepted.proofId());

		recordedADayEarlier(accepted.leadId());
		paperOwners().waiting(intakeId(accepted.leadId()), accepted.record());
		assertEquals(accepted.proofId(), landlordOk(recorder, accepted.leadId()).path("managed").path("proofId").asString(),
				"a colleague recorded since");
	}

	@Test
	void landlord_olderProofId_itsRecord() throws Exception {
		Accepted older = accepted("Read Managed Older");
		String record = paperOwners().record(recordPhone());
		jdbc.update("update landlord_parties set full_name = 'Newer Holder' where id = ?", record);
		String newer = paperOwners().accepted(intakeId(older.leadId()), record, Instant.now());

		JsonNode latest = landlordOk(manager, older.leadId());
		assertEquals(newer, latest.path("managed").path("proofId").asString());
		assertEquals("Newer Holder", latest.path("fullName").asString());
		Result asked = landlord(manager, older.leadId(), older.proofId());
		assertEquals(200, asked.status(), asked.rawBody());
		assertEquals(older.proofId(), asked.body().path("managed").path("proofId").asString());
		assertEquals(STORED_NAME, asked.body().path("fullName").asString());
		assertEquals(older.phone(), asked.body().path("phone").asString());
		assertEquals("CHECKED", asked.body().path("state").asString(), "of the current intake's latest evidence");
	}

	private List<String> otherLandlords(String leadId, String proofId) throws Exception {
		Result answer = landlord(manager, leadId, proofId);
		SurveyApiTestSupport.ok(answer);
		JsonNode managed = answer.body().path("managed");
		assertEquals(proofId, managed.path("proofId").asString());
		assertTrue(managed.path("otherLandlords").isArray(), managed.toString());
		List<String> others = new ArrayList<>();
		for (JsonNode other : managed.path("otherLandlords")) {
			assertEquals(List.of("proofId"), List.copyOf(AcquisitionApiTestSupport.fieldNames(other)));
			others.add(other.path("proofId").asString());
		}
		return others;
	}

	/** A lead that spoke for two landlords says so, by the latest acceptance of each and nothing else (PL-46). */
	@Test
	void landlord_otherLandlords_latestOfEach() throws Exception {
		Accepted first = accepted("Read Others");
		String lead = first.leadId();
		assertEquals(List.of(), otherLandlords(lead, first.proofId()));
		String again = paperOwners().accepted(intakeId(lead), first.record(), Instant.now().plusSeconds(1));
		assertEquals(List.of(), otherLandlords(lead, again), "of the same landlord");

		String second = paperOwners().accepted(intakeId(lead), paperOwners().record(recordPhone()), Instant.now().plusSeconds(2));
		String third = paperOwners().accepted(intakeId(lead), paperOwners().record(recordPhone()), Instant.now().plusSeconds(3));

		assertEquals(List.of(second, again), otherLandlords(lead, third));
		assertEquals(List.of(third, second), otherLandlords(lead, first.proofId()));
		assertEquals(List.of(third, again), otherLandlords(lead, second));
		paperOwners().cancel(third, Instant.now());
		assertEquals(List.of(again), otherLandlords(lead, second));
	}

	@Test
	void landlord_otherLandlords_managersOnly() throws Exception {
		Accepted first = accepted("Read Others Managers");
		String lead = first.leadId();
		jdbc.update("update landlord_parties set full_name = 'Nguyễn Thị Khác' where id = ?", first.record());
		String second = paperOwners().accepted(intakeId(lead), paperOwners().record(recordPhone()), Instant.now().plusSeconds(1));

		for (TestUser reader : List.of(leader, manager, admin)) {
			Result answer = landlord(reader, lead);
			SurveyApiTestSupport.ok(answer);
			assertEquals(first.proofId(),
					answer.body().path("managed").path("otherLandlords").path(0).path("proofId").asString());
			assertFalse(answer.rawBody().contains("Nguyễn Thị Khác") || answer.rawBody().contains(first.phone()), answer.rawBody());
		}
		assertEquals(second, landlordOk(leader, lead).path("managed").path("proofId").asString());
		assertReadsAsSale(sale, lead);
		assertTrue(landlordOk(sale, lead).path("managed").isNull());
	}

	@Test
	void landlord_foreignProofId_404() throws Exception {
		Accepted accepted = accepted("Read Managed Own");
		String foreign = accepted("Read Managed Foreign").proofId();
		String cancelled = paperOwners().accepted(intakeId(accepted.leadId()), accepted.record(), Instant.now());
		paperOwners().cancel(cancelled, Instant.now());
		String waiting = paperOwners().waiting(intakeId(accepted.leadId()), accepted.record());
		int before = accessRows(accepted.leadId(), "LANDLORD_READ");

		for (String proof : List.of(foreign, cancelled, waiting, UNKNOWN_ID, "%00", "A%00", "", "x".repeat(500))) {
			assertRefused(404, "NOT_FOUND", landlord(manager, accepted.leadId(), proof));
		}
		assertRefused(404, "NOT_FOUND", landlord(manager, selectedHouse("Read Managed None").leadId(), foreign));
		assertEquals(before, accessRows(accepted.leadId(), "LANDLORD_READ"));
		assertEquals(200, landlord(manager, accepted.leadId(), accepted.proofId()).status());
	}

	@Test
	void landlord_afterCancellation_managedNull() throws Exception {
		Accepted accepted = accepted("Read Managed Cancelled");
		paperOwners().cancel(accepted.proofId(), Instant.now());

		JsonNode landlord = landlordOk(manager, accepted.leadId());

		assertEquals("NONE", landlord.path("state").asString());
		assertReadsAsSale(manager, accepted.leadId());
	}

	/** The Sale types again: a manager still reads the record, and what waits beside it only as a state. */
	@Test
	void landlord_newerEvidenceWaits_managedNamesTheAccepted() throws Exception {
		Accepted accepted = accepted("Read Managed Newer");
		recordedADayEarlier(accepted.leadId());
		paperOwners().withdraw(accepted.proofId(), Instant.now());
		String typed = recordPhone();
		recorded(accepted.leadId(), NAME, typed);

		JsonNode landlord = landlordOk(manager, accepted.leadId());

		assertEquals("CHECK_REQUIRED", landlord.path("state").asString());
		assertEquals(accepted.proofId(), landlord.path("managed").path("proofId").asString());
		assertEquals(STORED_NAME, landlord.path("fullName").asString());
		assertEquals(accepted.phone(), landlord.path("phone").asString());
		String reference = jdbc.queryForObject("select file_reference from inventory_owner_proofs where id = ?", String.class,
				accepted.proofId());
		assertEquals(reference, landlord.path("fileReference").asString());
		assertValues(landlordOk(sale, accepted.leadId()), NAME, typed, "TITLE_CERTIFICATE", "2020-05-04", "HS-2026-00012");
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
