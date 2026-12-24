package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * An independent manager checks what the paper of a landlord says (property-create paper-owner spec 4.4, 5.2, 7.1, 7.2), with
 * the switch on. Needs Docker.
 */
class PaperCheckApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Giấy";
	private static final String OTHER_NAME = "Trần Văn Khác";
	/** The name of a record the fixture makes. */
	private static final String STORED_NAME = "Record Holder";

	@Override
	String phonePrefix() {
		return "0847";
	}

	/** Evidence that waits, of a landlord nobody knew. */
	private Passed waiting(String text) throws Exception {
		Passed passed = selectedHouse(text);
		recorded(passed.leadId(), NAME, recordPhone());
		return passed;
	}

	private static String text(JsonNode node, String field) {
		assertTrue(node.has(field), field + " " + node);
		return node.path(field).isNull() ? null : node.path(field).asString();
	}

	// ==================== the check context (spec 7.2) ====================

	@Test
	void context_showsStoredBesideTyped() throws Exception {
		String phone = recordPhone();
		String record = paperOwners().record(phone);
		Passed passed = selectedHouse("Context Stored");
		String lead = passed.leadId();
		recorded(lead, NAME, phone);

		Result answer = checkContext(manager, lead);

		assertEquals(200, answer.status(), answer.rawBody());
		assertTrue(answer.header("Cache-Control").contains("no-store"), answer.header("Cache-Control"));
		JsonNode context = answer.body();
		assertEquals(Set.of("proofId", "version", "landlordVersion", "questionVersion", "accepted", "onCurrentIntake", "gateReady",
				"recheckDue", "stopped", "countingRefusalUsed", "storedPhoneNotAccepted", "documentType", "documentDate",
				"fileReference", "recordedAt", "typedName", "typedPhone", "storedName", "storedPhone", "nameDiffers", "phoneDiffers",
				"pendingName", "pendingPhone", "nameAfterCheck", "sameAsLeadPhone", "leadPhoneUsable", "leadPhoneReason", "signals",
				"refusals"), new TreeSet<>(AcquisitionApiTestSupport.fieldNames(context)));
		assertEquals(proofInForce(lead), context.path("proofId").asString());
		assertEquals(versionOf(sale, lead), context.path("version").asLong());
		assertEquals(((Number) party(record).get("version")).longValue(), context.path("landlordVersion").asLong());
		assertEquals("landlord-check-2026-12", context.path("questionVersion").asString());
		for (String no : List.of("accepted", "recheckDue", "stopped", "countingRefusalUsed", "storedPhoneNotAccepted", "phoneDiffers",
				"sameAsLeadPhone")) {
			assertFalse(context.path(no).asBoolean(true), no);
		}
		for (String yes : List.of("onCurrentIntake", "gateReady", "nameDiffers", "leadPhoneUsable")) {
			assertTrue(context.path(yes).asBoolean(), yes);
		}
		assertEquals("TITLE_CERTIFICATE", context.path("documentType").asString());
		assertEquals("2020-05-04", context.path("documentDate").asString());
		assertEquals("HS-2026-00012", context.path("fileReference").asString());
		assertFalse(context.path("recordedAt").asString().isBlank());
		assertEquals(NAME, text(context, "typedName"));
		assertEquals(phone, text(context, "typedPhone"));
		assertEquals(STORED_NAME, text(context, "storedName"));
		assertEquals(phone, text(context, "storedPhone"));
		assertEquals(STORED_NAME, text(context, "nameAfterCheck"), "a record in use keeps its name");
		for (String none : List.of("pendingName", "pendingPhone", "leadPhoneReason")) {
			assertEquals(null, text(context, none), none);
		}

		String pending = recordPhone();
		jdbc.update("update landlord_parties set recheck_since = now(), pending_name = 'Pending Holder', pending_phone = ?,"
				+ " pending_name_by_user_id = ?, pending_phone_by_user_id = ? where id = ?", pending, manager.userId(), manager.userId(),
				record);
		recorded(lead, NAME, pending);
		JsonNode rechecked = checkContextOk(admin, lead);
		assertTrue(rechecked.path("recheckDue").asBoolean());
		assertTrue(rechecked.path("phoneDiffers").asBoolean());
		assertEquals("Pending Holder", text(rechecked, "pendingName"));
		assertEquals(pending, text(rechecked, "pendingPhone"));
	}

	/** Two Sales, one number, two names, and nobody verified the first one: the paper that is checked names the record. */
	@Test
	void context_unusedRecord_takesTheTypedName() throws Exception {
		String phone = recordPhone();
		recorded(selectedHouse("Context First Name").leadId(), NAME, phone);
		Passed second = selectedHouse("Context Second Name");
		recorded(second.leadId(), OTHER_NAME, phone);

		JsonNode context = checkContextOk(manager, second.leadId());

		assertEquals(NAME, text(context, "storedName"));
		assertEquals(OTHER_NAME, text(context, "nameAfterCheck"));
	}

	/** What a cancellation speaks of: the latest acceptance, with nothing typed left on it. */
	@Test
	void context_acceptedEvidence_forCancellation() throws Exception {
		Passed passed = selectedHouse("Context Accepted");
		String phone = recordPhone();
		String record = paperOwners().record(phone);
		String intake = intakeId(passed.leadId());
		String older = paperOwners().accepted(intake, record, Instant.now().minusSeconds(7200));
		String accepted = paperOwners().accepted(intake, record, Instant.now().minusSeconds(60));

		JsonNode context = checkContextOk(manager, passed.leadId());

		assertNotEquals(older, accepted);
		assertEquals(accepted, context.path("proofId").asString());
		assertTrue(context.path("accepted").asBoolean());
		assertEquals(null, text(context, "typedName"));
		assertEquals(null, text(context, "typedPhone"));
		assertFalse(context.path("nameDiffers").asBoolean(true));
		assertFalse(context.path("phoneDiffers").asBoolean(true));
		assertEquals(STORED_NAME, text(context, "nameAfterCheck"));
		assertFalse(context.path("storedPhoneNotAccepted").asBoolean(true));

		becomesStaffPhone(phone);
		assertTrue(checkContextOk(manager, passed.leadId()).path("storedPhoneNotAccepted").asBoolean());

		paperOwners().cancel(accepted, Instant.now());
		assertEquals(older, checkContextOk(manager, passed.leadId()).path("proofId").asString(), "one that was cancelled is over");
	}

	private Map<String, Long> signals(String leadId) throws Exception {
		JsonNode signals = checkContextOk(manager, leadId).path("signals");
		Map<String, Long> values = new TreeMap<>();
		AcquisitionApiTestSupport.fieldNames(signals).forEach(field -> values.put(field, signals.path(field).asLong(-1)));
		return values;
	}

	/** Each of these went up by one since then, and nothing else moved. */
	private Map<String, Long> moved(Map<String, Long> before, String leadId, String... fields) throws Exception {
		Map<String, Long> expected = new TreeMap<>(before);
		for (String field : fields) {
			expected.merge(field, 1L, Long::sum);
		}
		Map<String, Long> now = signals(leadId);
		assertEquals(expected, now, List.of(fields).toString());
		return now;
	}

	/** Evidence of this record on a lead of its own, recorded by this user. */
	private String elsewhere(String record, TestUser recorder) throws Exception {
		String proof = paperOwners().waiting(intakeId(selectedHouse("Context Elsewhere").leadId()), record);
		recordedBy(proof, recorder);
		return proof;
	}

	@Test
	void context_signals() throws Exception {
		String phone = recordPhone();
		String record = paperOwners().record(phone);
		String stranger = paperOwners().record(recordPhone());
		Passed passed = selectedHouse("Context Signals");
		String lead = passed.leadId();
		recorded(lead, NAME, phone);
		Map<String, Long> now = signals(lead);
		assertEquals(Set.of("recordProofs", "recordRefusals", "recorderProofs", "recorderRefusals", "otherOpenLeadsOfPhone",
				"otherOwnersOnPhone", "evidencesOnLead", "numbersOnLead", "staffPhonesRefusedOnLead", "discardedRecordsWithPhone",
				"otherIntakesWithFileReference"), now.keySet());
		for (String one : List.of("recordProofs", "recorderProofs", "evidencesOnLead", "numbersOnLead")) {
			assertEquals(1L, now.get(one), one);
		}

		String ofOther = elsewhere(record, otherSale);
		now = moved(now, lead, "recordProofs");
		paperOwners().refuse(ofOther, "OTHER", "NOT_ASKED", manager.userId());
		now.merge("recordProofs", -1L, Long::sum);
		now = moved(now, lead, "recordRefusals");
		paperOwners().refuse(elsewhere(stranger, sale), "OTHER", "NOT_ASKED", manager.userId());
		now = moved(now, lead, "recorderRefusals");
		voided(elsewhere(record, sale));
		now = moved(now, lead, "recorderProofs");

		Passed samePhone = selectedHouse("Context Same Phone");
		jdbc.update("update owner_leads set phone_normalized = (select phone_normalized from owner_leads where id = ?) where id = ?",
				lead, samePhone.leadId());
		now = moved(now, lead, "otherOpenLeadsOfPhone");
		paperOwners().waiting(intakeId(samePhone.leadId()), stranger);
		now = moved(now, lead, "otherOwnersOnPhone");

		String earlier = paperOwners().waiting(intakeId(lead), record);
		voided(earlier);
		recordedBy(earlier, otherSale);
		jdbc.update("update inventory_owner_proofs set typed_phone = ? where id = ?", phone, earlier);
		recorded(lead, NAME, phone);
		now.merge("recorderProofs", 1L, Long::sum);
		now.merge("evidencesOnLead", 1L, Long::sum);
		now = moved(now, lead, "evidencesOnLead");
		String otherNumber = recordPhone();
		jdbc.update("update inventory_owner_proofs set typed_phone = ? where id = ?", otherNumber, earlier);
		now = moved(now, lead, "numbersOnLead");
		// What was typed is gone, and the record it became has a number that is counted already; then another record's
		jdbc.update("update inventory_owner_proofs set typed_phone = null, name_on_document = null, typed_cleared_at = now()"
				+ " where id = ?", earlier);
		now.merge("numbersOnLead", -1L, Long::sum);
		now = moved(now, lead);
		jdbc.update("update inventory_owner_proofs set party_id = ? where id = ?", stranger, earlier);
		now = moved(now, lead, "numbersOnLead");

		String insert = "insert into inventory_access_logs (user_id, lead_id, party_id, action, accessed_at) values (?, ?, ?,"
				+ " 'LANDLORD_PHONE_REFUSED', now())";
		jdbc.update(insert, manager.userId(), lead, record);
		now = moved(now, lead);
		jdbc.update(insert, sale.userId(), lead, null);
		now = moved(now, lead, "staffPhonesRefusedOnLead");
		String discarded = paperOwners().record(recordPhone());
		jdbc.update("update landlord_parties set checked_at = null, discarded_at = now(), phone = ? where id = ?", phone, discarded);
		now = moved(now, lead, "discardedRecordsWithPhone");

		String sameFile = "update inventory_owner_proofs set file_reference = (select file_reference from inventory_owner_proofs where"
				+ " id = ?) where id = ?";
		jdbc.update(sameFile, proofInForce(lead), ofOther);
		now = moved(now, lead, "otherIntakesWithFileReference");
		String sameIntake = paperOwners().waiting((String) jdbc.queryForObject("select intake_id from inventory_owner_proofs where"
				+ " id = ?", String.class, ofOther), stranger);
		recordedBy(sameIntake, otherSale);
		jdbc.update(sameFile, proofInForce(lead), sameIntake);
		moved(now, lead);
	}

	/** Every earlier refusal of the lead, an account's confirmation included, for the next checker. */
	@Test
	void context_refusals_accountOnesIncluded() throws Exception {
		Passed passed = accountRefusedBy(manager, "Context Refusals");
		String lead = passed.leadId();
		recorded(lead, NAME, recordPhone());
		paperOwners().refuse(proofInForce(lead), "OTHER_PERSON", "STAFF", admin.userId());
		recorded(lead, NAME, recordPhone());

		JsonNode refusals = checkContextOk(manager, lead).path("refusals");

		assertEquals(2, refusals.size(), refusals.toString());
		assertEquals("Reached a stranger", refusals.path(0).path("basis").asString());
		assertEquals(null, text(refusals.path(0), "reason"));
		assertEquals(null, text(refusals.path(0), "leadSentBy"));
		assertEquals("The checker noted this", refusals.path(1).path("basis").asString());
		assertEquals("OTHER_PERSON", refusals.path(1).path("reason").asString());
		assertEquals("STAFF", refusals.path(1).path("leadSentBy").asString());
		assertFalse(refusals.path(1).path("checkedAt").asString().isBlank());
	}

	/** An account confirmed on this lead, and this checker refused it; the lead may move to paper. */
	private Passed accountRefusedBy(TestUser checker, String text) throws Exception {
		Passed passed = house(unique(text));
		onAccountPath(() -> proved(passed, owner()));
		SurveyApiTestSupport.ok(refuse(checker, passed.leadId(), proofIdOf(passed.leadId()), "Reached a stranger",
				versionOf(checker, passed.leadId())));
		return passed;
	}

	@Test
	void context_countingRefusalUsed() throws Exception {
		Passed fresh = waiting("Context No Refusal");
		assertFalse(checkContextOk(manager, fresh.leadId()).path("countingRefusalUsed").asBoolean(true));

		Passed passed = accountRefusedBy(manager, "Context Refusal Used");
		recorded(passed.leadId(), NAME, recordPhone());

		assertTrue(checkContextOk(manager, passed.leadId()).path("countingRefusalUsed").asBoolean());
		assertFalse(checkContextOk(admin, passed.leadId()).path("countingRefusalUsed").asBoolean(true));
	}

	/** The hint is no attempt: it leaves the row of a read and nothing else. */
	@Test
	void context_storedPhoneBecameStaff_noRefusalRow() throws Exception {
		Passed passed = waiting("Context Staff Phone");
		String lead = passed.leadId();
		assertFalse(checkContextOk(manager, lead).path("storedPhoneNotAccepted").asBoolean(true));

		becomesStaffPhone((String) party(partyOf(lead)).get("phone"));

		assertTrue(checkContextOk(manager, lead).path("storedPhoneNotAccepted").asBoolean());
		assertEquals(Map.of(READ, 2), checkRows(lead));

		paperOwners().recheck(partyOf(lead), Instant.now());
		paperOwners().phone(partyOf(lead), null);
		int asked = ports.staffContactCalls();
		assertFalse(checkContextOk(manager, lead).path("storedPhoneNotAccepted").asBoolean(true));
		assertEquals(asked, ports.staffContactCalls(), "without a number there is nothing to ask");
	}

	@Test
	void context_staffAnswerMissing_notAccepted() throws Exception {
		Passed passed = waiting("Context No Staff Answer");
		ports.staffContact(LandlordTestPorts.Mode.LEAVES_OUT);

		assertTrue(checkContextOk(manager, passed.leadId()).path("storedPhoneNotAccepted").asBoolean());
	}

	private void assertLeadPhone(String leadId, String reasonOrNull) throws Exception {
		JsonNode context = checkContextOk(manager, leadId);
		assertEquals(reasonOrNull, text(context, "leadPhoneReason"));
		assertEquals(reasonOrNull == null, context.path("leadPhoneUsable").asBoolean(), context.toString());
	}

	@Test
	void context_leadPhoneReasons() throws Exception {
		Passed same = selectedHouse("Context Lead Phone Same");
		recorded(same.leadId(), NAME, survey.phone(same.leadId()));
		assertTrue(checkContextOk(manager, same.leadId()).path("sameAsLeadPhone").asBoolean());

		String dropped = waiting("Context Lead Phone Dropped").leadId();
		assertLeadPhone(dropped, null);
		jdbc.update("insert into landlord_party_history (id, party_id, type, actor_user_id, lead_id, occurred_at) values (?, ?,"
				+ " 'LEAD_PHONE_DROPPED', ?, ?, now())", (long) SEQUENCE.incrementAndGet(), partyOf(dropped), manager.userId(), dropped);
		assertLeadPhone(dropped, "DROPPED");
		String record = partyOf(dropped);
		paperOwners().refuse(proofInForce(dropped), "OTHER", "STAFF", admin.userId());
		paperOwners().waiting(intakeId(dropped), record);
		assertLeadPhone(dropped, "STAFF_SENT_LEAD");
		String leadPhone = "+84" + survey.phone(dropped).substring(1);
		becomesStaffPhone(leadPhone);
		assertLeadPhone(dropped, "STAFF_PHONE");
		ports.leadPhone(LandlordTestPorts.Mode.LEAVES_OUT);
		assertLeadPhone(dropped, "NO_ANSWER");
	}

	/** The lead's phone stays on the lead page (spec 7.2). */
	@Test
	void context_neverHoldsTheLeadsPhone() throws Exception {
		Passed passed = waiting("Context Lead Phone Hidden");

		Result answer = checkContext(manager, passed.leadId());

		SurveyApiTestSupport.ok(answer);
		assertFalse(answer.rawBody().contains(survey.phone(passed.leadId()).substring(1)), answer.rawBody());
	}

	private void hourPasses(String leadId) {
		jdbc.update("update inventory_access_logs set accessed_at = accessed_at - interval '61 minutes' where lead_id = ?", leadId);
	}

	@Test
	void context_excluded_403_logged() throws Exception {
		Passed passed = waiting("Context Excluded");
		String lead = passed.leadId();
		TestUser worker = staff("Context Worker", "SALES_MANAGER");
		workedOn(lead, worker);

		for (int i = 0; i < 2; i++) {
			Result answer = checkContext(worker, lead);
			assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", answer);
			assertEquals(Set.of("code", "message", "errors", "correlationId"),
					new TreeSet<>(AcquisitionApiTestSupport.fieldNames(answer.body())));
		}
		assertEquals(Map.of(DENIED, 1), checkRows(lead));
		Map<String, Object> row = jdbc.queryForMap("select * from inventory_access_logs where lead_id = ? and action = ?", lead, DENIED);
		assertEquals(worker.userId(), row.get("user_id"));
		assertEquals(intakeId(lead), row.get("intake_id"));
		assertEquals(partyOf(lead), row.get("party_id"));

		hourPasses(lead);
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", checkContext(worker, lead));
		assertEquals(Map.of(DENIED, 2), checkRows(lead));
	}

	/** A lead without evidence on paper holds nothing that somebody tried to check; refused evidence is some (P4-D19). */
	@Test
	void context_excludedWithoutEvidence_noLogRow() throws Exception {
		Passed passed = selectedHouse("Context Excluded Nothing");
		String lead = passed.leadId();
		TestUser worker = staff("Context Worker", "SALES_MANAGER");
		workedOn(lead, worker);

		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", checkContext(worker, lead));
		assertEquals(Map.of(), checkRows(lead));

		recorded(lead, NAME, recordPhone());
		paperOwners().refuse(proofInForce(lead), "OTHER", "NOT_ASKED", manager.userId());
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", checkContext(worker, lead));
		assertEquals(Map.of(DENIED, 1), checkRows(lead));
	}

	@Test
	void context_denialLogFails_same403() throws Exception {
		Passed passed = waiting("Context Denial Log");
		TestUser worker = staff("Context Worker", "SALES_MANAGER");
		workedOn(passed.leadId(), worker);

		whileLogFails(DENIED, () -> {
			assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", checkContext(worker, passed.leadId()));
			return null;
		});

		assertEquals(Map.of(), checkRows(passed.leadId()));
	}

	@Test
	void context_portThrows_storesNothing() throws Exception {
		Passed passed = waiting("Context Port Fails");
		for (Runnable failure : List.<Runnable>of(() -> ports.visitor(LandlordTestPorts.Mode.FAILS),
				() -> ports.leadPhone(LandlordTestPorts.Mode.FAILS), () -> ports.staffContact(LandlordTestPorts.Mode.FAILS))) {
			failure.run();
			assertEquals(500, checkContext(manager, passed.leadId()).status());
			assertEquals(Map.of(), checkRows(passed.leadId()));
			ports.reset();
		}
		checkContextOk(manager, passed.leadId());
	}

	@Test
	void context_accountPath_409() throws Exception {
		Passed passed = house(unique("Context Account"));
		onAccountPath(() -> proved(passed, owner()));

		assertRefused(409, "OWNER_PATH_CLOSED", checkContext(manager, passed.leadId()));
		assertEquals(Map.of(), checkRows(passed.leadId()));
	}

	@Test
	void context_noEvidence_409() throws Exception {
		assertRefused(409, "INTAKE_STATE", checkContext(manager, selectedHouse("Context Nothing").leadId()));
	}

	@Test
	void context_refusedEvidence_409() throws Exception {
		Passed passed = waiting("Context Refused");
		paperOwners().refuse(proofInForce(passed.leadId()), "OTHER", "NOT_ASKED", manager.userId());

		assertRefused(409, "INTAKE_STATE", checkContext(admin, passed.leadId()));
	}

	/** Nobody calls in vain: an acceptance would be refused for each of these (P4-D2). */
	@Test
	void context_stopped_saysSo() throws Exception {
		String record = paperOwners().record(recordPhone());
		String stoppedAll = selectedHouse("Context Stopped").leadId();
		paperOwners().waiting(intakeId(stoppedAll), record);
		assertFalse(checkContextOk(manager, stoppedAll).path("stopped").asBoolean(true));
		paperOwners().stopAll(record);
		assertTrue(checkContextOk(manager, stoppedAll).path("stopped").asBoolean());
		paperOwners().active(record);
		assertTrue(checkContextOk(manager, stoppedAll).path("stopped").asBoolean(), "it stopped once");

		String another = paperOwners().record(recordPhone());
		String lead = selectedHouse("Context Withdrawn").leadId();
		paperOwners().waiting(intakeId(lead), another);
		assertFalse(checkContextOk(manager, lead).path("stopped").asBoolean(true));
		String withdrawn = paperOwners().accepted(intakeId(selectedHouse("Context Withdrawn Too").leadId()), another,
				Instant.now().minusSeconds(60));
		paperOwners().withdraw(withdrawn, Instant.now());
		assertTrue(checkContextOk(manager, lead).path("stopped").asBoolean());
	}

	/** A checker finds evidence on a row that a new survey left behind, also after the switch went off. */
	@Test
	void context_rowNoLongerCurrent_switchedOff() throws Exception {
		Passed first = waiting("Context Earlier Row");
		String lead = first.leadId();
		String proof = proofInForce(lead);
		Object version = intakeRow(lead).get("version");
		fixture.requalify(leader, first.checklistId(), "OTHER");
		fixture.revisit(leader, sale, lead, "WHOLE", "HOUSE", unique("Context Later Row"), "A1");
		ports.paperPath(false);

		JsonNode context = checkContextOk(manager, lead);

		assertEquals(proof, context.path("proofId").asString());
		assertFalse(context.path("onCurrentIntake").asBoolean(true));
		assertTrue(context.path("gateReady").asBoolean());
		assertFalse(context.path("stopped").asBoolean(true));
		assertEquals(((Number) version).longValue(), context.path("version").asLong(), "the version of the evidence's row");
	}

	/** A completed row keeps its evidence when a new row is opened; only the current row's can be accepted. */
	@Test
	void context_twoWaiting_currentRowFirst() throws Exception {
		Passed first = house(unique("Context Two Waiting"));
		String lead = first.leadId();
		onAccountPath(() -> createdHouse(first, owner()));
		String record = paperOwners().record(recordPhone());
		paperOwners().paperResult(lead, record, Instant.now().minusSeconds(60));
		String completedRow = intakeId(lead);
		String onCompleted = paperOwners().waiting(completedRow, record);
		assertEquals(onCompleted, checkContextOk(manager, lead).path("proofId").asString());
		fixture.requalify(leader, first.checklistId(), "OTHER");
		Passed second = fixture.revisit(leader, sale, lead, "WHOLE", "HOUSE", unique("Context Two Waiting"), "A1");
		selected(lead, second.spaceIds());
		assertNotEquals(completedRow, intakeId(lead));
		String onCurrent = paperOwners().waiting(intakeId(lead), record);
		jdbc.update("update inventory_owner_proofs set recorded_at = recorded_at - interval '1 day' where id = ?", onCurrent);

		JsonNode context = checkContextOk(manager, lead);
		assertEquals(onCurrent, context.path("proofId").asString());
		assertTrue(context.path("onCurrentIntake").asBoolean());

		voided(onCurrent);
		JsonNode left = checkContextOk(manager, lead);
		assertEquals(onCompleted, left.path("proofId").asString());
		assertFalse(left.path("onCurrentIntake").asBoolean(true));
	}

}
