package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.HibernateStatementCounter;
import vn.sunvibe.HibernateStatementCounter.Measured;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.brokerage.AgreementFixture;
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
				"recheckDue", "stopped", "countingRefusalUsed", "storedPhoneNotAccepted", "boundByAnswer", "documentType", "documentDate",
				"fileReference", "recordedAt", "typedName", "typedPhone", "storedName", "storedPhone", "nameDiffers", "phoneDiffers",
				"pendingName", "pendingPhone", "nameAfterCheck", "sameAsLeadPhone", "leadPhoneUsable", "leadPhoneReason", "signals",
				"refusals", "returnAfterWithdrawal", "earliestContactAfter", "latestStopOnAnyHome", "accountWithdrawnAt",
				"withdrawals", "landlordStoppedBefore", "recordInUse", "otherEvidence", "recheckOnly", "recheck", "phoneReleases",
				"phoneRestorations", "correction", "pendingPhoneNotAccepted", "accountConfirmations"),
				new TreeSet<>(AcquisitionApiTestSupport.fieldNames(context)));
		assertEquals(proofInForce(lead), context.path("proofId").asString());
		assertEquals(versionOf(sale, lead), context.path("version").asLong());
		assertEquals(((Number) party(record).get("version")).longValue(), context.path("landlordVersion").asLong());
		assertEquals("landlord-check-2027-01", context.path("questionVersion").asString());
		for (String no : List.of("accepted", "recheckDue", "stopped", "countingRefusalUsed", "storedPhoneNotAccepted", "boundByAnswer",
				"phoneDiffers", "sameAsLeadPhone", "landlordStoppedBefore")) {
			assertFalse(context.path(no).asBoolean(true), no);
		}
		for (String yes : List.of("onCurrentIntake", "gateReady", "nameDiffers", "leadPhoneUsable", "recordInUse")) {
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
		for (String none : List.of("pendingName", "pendingPhone", "leadPhoneReason", "earliestContactAfter", "latestStopOnAnyHome",
				"accountWithdrawnAt")) {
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

	/** A discarded record keeps its phone for a while, and the same phone given again makes another record. */
	@Test
	void context_samePhoneGivenAgain_countsOnce() throws Exception {
		String phone = recordPhone();
		String lead = selectedHouse("Context Phone Again").leadId();
		PaperOwnerFixture paper = paperOwners();
		String first = paper.record(phone);
		paper.cancel(paper.accepted(intakeId(lead), first, Instant.now().minusSeconds(7200)), Instant.now().minusSeconds(3600));
		assertEquals(1, jdbc.update("update landlord_parties set checked_at = null, discarded_at = ? where id = ?",
				Timestamp.from(Instant.now()), first));
		paper.accepted(intakeId(lead), paper.record(phone), Instant.now().minusSeconds(1800));

		Map<String, Long> signals = signals(lead);

		assertEquals(2L, signals.get("evidencesOnLead"));
		assertEquals(1L, signals.get("numbersOnLead"));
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

	/** The signals of a record named by one other intake and by three, and of one lead of the phone and of three. */
	@Test
	void context_signals_sameStatementsForOneAndForThree() throws Exception {
		String small = signalled(1);
		String large = signalled(3);

		assertEquals(List.of(2L, 1L), List.of(signals(small).get("recordProofs"), signals(small).get("otherOwnersOnPhone")));
		assertEquals(List.of(4L, 3L), List.of(signals(large).get("recordProofs"), signals(large).get("otherOwnersOnPhone")));
		Measured ofSmall = HibernateStatementCounter.ofRequests(() -> checkContextOk(manager, small));
		Measured ofLarge = HibernateStatementCounter.ofRequests(() -> checkContextOk(manager, large));
		assertTrue(ofSmall.statements() > 0, "the request's statements are counted");
		assertEquals(ofSmall.statements(), ofLarge.statements());
	}

	/** A lead with evidence under check, whose record and phone this many other leads name, the phone's for other landlords. */
	private String signalled(int size) throws Exception {
		String phone = recordPhone();
		String record = paperOwners().record(phone);
		String lead = selectedHouse("Counted Signals").leadId();
		recorded(lead, NAME, phone);
		for (int i = 0; i < size; i++) {
			elsewhere(record, sale);
			String samePhone = selectedHouse("Counted Phone").leadId();
			paperOwners().waiting(intakeId(samePhone), paperOwners().record(recordPhone()));
			jdbc.update("update owner_leads set phone_normalized = (select phone_normalized from owner_leads where id = ?)"
					+ " where id = ?", lead, samePhone);
		}
		return lead;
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

		for (Map.Entry<String, Boolean> reason : Map.of("DOCUMENT_MISSING", false, "OTHER_PERSON", true).entrySet()) {
			String lead = waiting("Context Refusal Paper").leadId();
			paperRefused(manager, lead, reason.getKey());
			recorded(lead, NAME, recordPhone());
			assertEquals(reason.getValue(), checkContextOk(manager, lead).path("countingRefusalUsed").asBoolean(), reason.getKey());
			assertFalse(checkContextOk(admin, lead).path("countingRefusalUsed").asBoolean(true), reason.getKey());
		}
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
		assertTrue(checkContextOk(manager, stoppedAll).path("stopped").asBoolean(), "this evidence died with the stop");

		String another = paperOwners().record(recordPhone());
		String lead = selectedHouse("Context Withdrawn").leadId();
		paperOwners().waiting(intakeId(lead), another);
		assertFalse(checkContextOk(manager, lead).path("stopped").asBoolean(true));
		String withdrawn = paperOwners().accepted(intakeId(selectedHouse("Context Withdrawn Too").leadId()), another,
				Instant.now().minusSeconds(60));
		paperOwners().withdraw(withdrawn, Instant.now());
		assertFalse(checkContextOk(manager, lead).path("stopped").asBoolean(true), "a stop that a later call can answer");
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
		// No command leaves two of them waiting any more: the selection ended the one on the result, as
		// PaperTargetApiPostgresTest.newSelection_endsEvidenceWaitingOnTheResult shows. Rows from before that rule can still
		// hold both, so the read has to order them.
		jdbc.update("update inventory_owner_proofs set voided_at = null where id = ?", onCompleted);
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

	// ==================== accepting (spec 4.4, US-11 AC-5) ====================

	private Map<String, Object> accepting(TestUser checker, String leadId) throws Exception {
		return meeting(checkContextOk(checker, leadId));
	}

	/** This acceptance is refused with the code at these fields, and nothing changes. */
	private Result assertNotAccepted(int status, String code, String leadId, Map<String, Object> body, String... fields) throws Exception {
		return assertNotAccepted(manager, status, code, leadId, body, fields);
	}

	private Result assertNotAccepted(TestUser caller, int status, String code, String leadId, Map<String, Object> body, String... fields)
			throws Exception {
		return assertNothingStored(status, code, leadId, () -> accept(caller, leadId, body), fields);
	}

	@Test
	void accept_byCall_confirmsTheRow() throws Exception {
		String lead = waiting("Accept By Call").leadId();
		String proof = proofInForce(lead);
		Map<String, Object> body = call(checkContextOk(manager, lead), "LANDLORD", "LANDLORD_PHONE", "LEAD_PHONE");

		Result answer = accept(manager, lead, body);

		assertEquals(200, answer.status(), answer.rawBody());
		assertTrue(answer.header("Cache-Control").contains("no-store"), answer.header("Cache-Control"));
		assertEquals("OWNER_CONFIRMED", answer.body().path("status").asString(), answer.rawBody());
		assertEquals("CHECKED", answer.body().path("paperOwner").path("state").asString());
		assertTrue(answer.body().path("version").asLong() > (Long) body.get("expectedVersion"), answer.rawBody());
		Map<String, Object> stored = evidenceInForce(lead);
		assertEquals(proof, stored.get("id"));
		Object checkedAt = stored.get("owner_check_at");
		Map<String, Object> expected = new TreeMap<>(Map.of("owner_check", "DONE", "confirmed_at",
				Timestamp.from(Instant.parse((String) body.get("contactedAt")).truncatedTo(ChronoUnit.MICROS)), "statement_version", QUESTIONS,
				"check_method", "CALL", "numbers_used", "LEAD_PHONE,LANDLORD_PHONE", "lead_sent_by", "LANDLORD", "owner_check_by_user_id",
				manager.userId(), "owner_check_basis", body.get("basis"), "file_reference", "HS-2026-00012"));
		expected.forEach((column, value) -> assertEquals(value, stored.get(column), column));
		for (String cleared : List.of("name_on_document", "typed_phone", "typed_cleared_at", "refusal_reason", "cancelled_at")) {
			assertNull(stored.get(cleared), cleared);
		}
		Map<String, Object> party = party(stored.get("party_id"));
		assertEquals("ACTIVE", party.get("state"));
		assertEquals(checkedAt, party.get("checked_at"), "the time of the acceptance, not of the call");
		assertEquals(List.of("CREATED", "ACCEPTED"), historyOf(party.get("id")));
		Map<String, Object> entry = lastHistory(party.get("id"));
		new TreeMap<>(Map.of("actor_user_id", manager.userId(), "lead_id", lead, "proof_id", proof, "basis", body.get("basis"),
				"contacted_at", stored.get("confirmed_at"), "check_method", "CALL", "numbers_used", "LEAD_PHONE,LANDLORD_PHONE", "lead_sent_by",
				"LANDLORD", "question_version", QUESTIONS, "occurred_at", checkedAt))
				.forEach((column, value) -> assertEquals(value, entry.get(column), column));
	}

	@Test
	void accept_inPerson_storesMethod() throws Exception {
		String lead = waiting("Accept In Person").leadId();

		SurveyApiTestSupport.ok(accept(admin, lead, with(accepting(admin, lead), "leadSentBy", "STAFF")));

		Map<String, Object> stored = evidenceInForce(lead);
		assertEquals("IN_PERSON", stored.get("check_method"));
		assertNull(stored.get("numbers_used"));
		assertEquals("STAFF", stored.get("lead_sent_by"));
		assertEquals(admin.userId(), stored.get("owner_check_by_user_id"));
		assertNull(lastHistory(stored.get("party_id")).get("numbers_used"));
	}

	/** A checker may have met the landlord before anybody typed the paper (BR-26 (g)). */
	@Test
	void accept_callBeforeRecording_ok() throws Exception {
		String lead = waiting("Accept Earlier Call").leadId();
		String earlier = Instant.now().minusSeconds(3 * 24 * 3600).truncatedTo(ChronoUnit.SECONDS).toString();

		SurveyApiTestSupport.ok(accept(manager, lead, with(accepting(manager, lead), "contactedAt", earlier)));

		assertEquals(Timestamp.from(Instant.parse(earlier)), evidenceInForce(lead).get("confirmed_at"));
	}

	/** One landlord, two homes, one call (BR-27). */
	@Test
	void accept_oneCallTwoEvidences_ok() throws Exception {
		String phone = recordPhone();
		String called = Instant.now().minusSeconds(120).truncatedTo(ChronoUnit.SECONDS).toString();
		List<String> leads = new ArrayList<>();
		for (int i = 0; i < 2; i++) {
			String lead = selectedHouse("Accept One Call").leadId();
			recorded(lead, NAME, phone);
			leads.add(lead);
		}

		for (String lead : leads) {
			SurveyApiTestSupport.ok(accept(manager, lead, with(accepting(manager, lead), "contactedAt", called)));
			assertEquals(Timestamp.from(Instant.parse(called)), evidenceInForce(lead).get("confirmed_at"));
		}
		assertEquals(partyOf(leads.getFirst()), partyOf(leads.getLast()));
	}

	/** A whole minute, written with its seconds: the contract's date-time has them, and OffsetDateTime.toString() drops them at 0. */
	@Test
	void accept_offsetTime_sameMoment() throws Exception {
		String lead = waiting("Accept Offset Time").leadId();
		OffsetDateTime inVietnam = Instant.now().minusSeconds(300).truncatedTo(ChronoUnit.MINUTES).atOffset(ZoneOffset.ofHours(7));

		SurveyApiTestSupport.ok(accept(manager, lead, with(accepting(manager, lead), "contactedAt",
				DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(inVietnam))));

		assertEquals(Timestamp.from(inVietnam.toInstant()), evidenceInForce(lead).get("confirmed_at"));
	}

	@Test
	void accept_survivesReassignment() throws Exception {
		String lead = waiting("Accept Reassigned").leadId();
		accepted(manager, lead);

		fixture.checklists().reassign(leader, lead, otherSale);

		JsonNode block = blockOk(otherSale, lead);
		assertEquals("OWNER_CONFIRMED", block.path("status").asString(), block.toString());
		assertEquals("CHECKED", block.path("paperOwner").path("state").asString());
	}

	/** A home on paper whose own evidence is over, but not by a stop, and new evidence that waits on its row. Answers the old one. */
	private String waitingOnPaperResult(Passed passed) throws Exception {
		onAccountPath(() -> createdHouse(passed, owner()));
		String phone = recordPhone();
		String named = paperOwners().paperResult(passed.leadId(), paperOwners().record(phone), Instant.now().minusSeconds(3600));
		voided(named);
		recorded(passed.leadId(), NAME, phone);
		return named;
	}

	@Test
	void accept_onCompletedRow_keepsProofId() throws Exception {
		Passed passed = house(unique("Accept Completed"));
		String named = waitingOnPaperResult(passed);
		Map<String, Object> before = intakeRow(passed.leadId());

		JsonNode block = accepted(manager, passed.leadId());

		assertEquals("COMPLETED", block.path("status").asString(), block.toString());
		assertEquals("CHECKED", block.path("paperOwner").path("state").asString());
		Map<String, Object> after = intakeRow(passed.leadId());
		assertEquals(named, after.get("proof_id"));
		assertEquals((Long) before.get("version") + 1, after.get("version"));
		assertNotEquals(named, proofInForce(passed.leadId()));
	}

	/** The assignee goes on as on an account's checked confirmation. */
	@Test
	void accept_opensEveryGate() throws Exception {
		Passed passed = waiting("Accept Later Steps");
		assertStepsRefused("OWNER_PROOF_REQUIRED", passed);

		accepted(manager, passed.leadId());

		assertStepsOpen(sale, passed);
		SurveyApiTestSupport.ok(stepsToAResult().get("completion").send(sale, passed, versionOf(sale, passed.leadId())));
		assertEquals("COMPLETED", intakeRow(passed.leadId()).get("status"));
	}

	/** Two Sales, one number, two names: the paper that is checked first names the record. */
	@Test
	void accept_unusedRecord_takesItsEvidencesName() throws Exception {
		String phone = recordPhone();
		String first = selectedHouse("Accept Name First").leadId();
		recorded(first, NAME, phone);
		String second = selectedHouse("Accept Name Second").leadId();
		fixture.checklists().reassign(leader, second, otherSale);
		SurveyApiTestSupport.ok(record(otherSale, second, evidence(OTHER_NAME, phone, versionOf(otherSale, second))));
		String record = partyOf(first);
		assertEquals(NAME, party(record).get("full_name"));

		accepted(manager, second);

		assertEquals(OTHER_NAME, party(record).get("full_name"));
		assertEquals(otherSale.userId(), party(record).get("name_by_user_id"));
		Object version = party(record).get("version");
		accepted(manager, first);
		assertEquals(OTHER_NAME, party(record).get("full_name"));
		assertEquals(version, party(record).get("version"), "nothing of the record changed");
	}

	@Test
	void accept_afterTypingErrorCorrected_ok() throws Exception {
		String lead = selectedHouse("Accept Corrected").leadId();
		recorded(lead, OTHER_NAME, recordPhone());
		String record = partyOf(lead);
		String right = recordPhone();
		recorded(lead, NAME, right);

		accepted(manager, lead);

		assertEquals(record, partyOf(lead));
		assertEquals(NAME, party(record).get("full_name"));
		assertEquals(right, party(record).get("phone"));
		assertEquals(List.of("CREATED", "NAME_OR_PHONE_CORRECTED", "ACCEPTED"), historyOf(record));
	}

	/** A request that the account declined withdraws nothing (PL-32). */
	@Test
	void accept_callBeforeDeclinedRequest_ok() throws Exception {
		Passed passed = selectedHouse("Accept Declined");
		String called = Instant.now().minusSeconds(3600).truncatedTo(ChronoUnit.SECONDS).toString();
		TestUser account = owner();
		Issued issued = onAccountPath(() -> issued(passed.leadId(), address(account)));
		assertEquals(204, decline(account, issued.requestId(), issued.code()).status());
		recorded(passed.leadId(), NAME, recordPhone());

		assertFalse(checkContextOk(manager, passed.leadId()).path("stopped").asBoolean(true));
		SurveyApiTestSupport.ok(accept(manager, passed.leadId(), with(accepting(manager, passed.leadId()), "contactedAt", called)));
	}

	/** An event makes its actor somebody who worked the lead, and a checker is none (I-4). */
	@Test
	void check_writesNoEvent() throws Exception {
		String lead = waiting("Check No Event").leadId();
		String events = "select count(*) from inventory_intake_events e join inventory_intakes i on i.id = e.intake_id where i.lead_id = ?";
		int before = count(events, lead);

		accepted(manager, lead);

		assertEquals(before, count(events, lead));
		checkContextOk(manager, lead);
	}

	@Test
	void checks_switchedOff_goOn() throws Exception {
		String lead = waiting("Check Switched Off").leadId();
		ports.paperPath(false);

		JsonNode block = accepted(manager, lead);

		assertEquals("PAPER", block.path("ownerPath").asString(), block.toString());
		assertEquals("CHECKED", block.path("paperOwner").path("state").asString());
	}

	// ==================== refusals of an acceptance ====================

	@Test
	void accept_leadPhoneRules() throws Exception {
		String other = waiting("Accept Lead Phone Other").leadId();
		JsonNode context = checkContextOk(manager, other);
		for (Map<String, Object> body : List.of(call(context, "OTHER_NOT_STAFF", "LEAD_PHONE", "LANDLORD_PHONE"),
				call(context, "STAFF", "LEAD_PHONE", "LANDLORD_PHONE"), call(context, "LANDLORD", "LEAD_PHONE"),
				call(context, "LANDLORD", "LANDLORD_PHONE"), call(context, "LANDLORD", "ORIGINAL_DOCUMENT_PHONE"),
				with(meeting(context), "numbersUsed", List.of("LEAD_PHONE")), with(meeting(context), "numbersUsed", List.of()))) {
			assertNotAccepted(400, "PAPER_CHECK_INCOMPLETE", other, body, "numbersUsed");
		}
		SurveyApiTestSupport.ok(accept(manager, other, call(context, "OTHER_NOT_STAFF", "ORIGINAL_DOCUMENT_PHONE", "LANDLORD_PHONE")));

		String same = selectedHouse("Accept Lead Phone Same").leadId();
		recorded(same, NAME, survey.phone(same));
		SurveyApiTestSupport.ok(accept(manager, same, call(checkContextOk(manager, same), "LANDLORD", "LEAD_PHONE")));

		String staffs = waiting("Accept Lead Phone Staff").leadId();
		becomesStaffPhone("+84" + survey.phone(staffs).substring(1));
		assertNotAccepted(400, "PAPER_CHECK_INCOMPLETE", staffs,
				call(checkContextOk(manager, staffs), "LANDLORD", "LEAD_PHONE", "LANDLORD_PHONE"), "numbersUsed");
	}

	/** Staff sent the lead: that stays known, whatever became of the check that heard it (PL-16). */
	@Test
	void accept_afterCancelledStaffCheck_leadPhoneRefused() throws Exception {
		String lead = selectedHouse("Accept After Staff").leadId();
		String cancelled = paperOwners().accepted(intakeId(lead), paperOwners().record(recordPhone()), Instant.now().minusSeconds(60));
		jdbc.update("update inventory_owner_proofs set lead_sent_by = 'STAFF', check_method = 'IN_PERSON', numbers_used = null where id = ?",
				cancelled);
		paperOwners().cancel(cancelled, Instant.now());
		recorded(lead, NAME, recordPhone());
		JsonNode context = checkContextOk(manager, lead);

		assertNotAccepted(400, "PAPER_CHECK_INCOMPLETE", lead, call(context, "LANDLORD", "LEAD_PHONE", "LANDLORD_PHONE"), "numbersUsed");
		SurveyApiTestSupport.ok(accept(manager, lead, call(context, "LANDLORD", "ORIGINAL_DOCUMENT_PHONE", "LANDLORD_PHONE")));
	}

	/** The assignee records a letter of authority on the block as it is now. */
	private void recordedLetter(String leadId, String phone) throws Exception {
		SurveyApiTestSupport.ok(record(sale, leadId, with(evidence(NAME, phone, versionOf(sale, leadId)), "documentType", "AUTHORIZATION")));
	}

	/** Whoever signs for the owner is not the owner (E-12). */
	@Test
	void accept_authorization_400() throws Exception {
		String lead = selectedHouse("Accept Letter").leadId();
		recordedLetter(lead, recordPhone());

		assertNotAccepted(400, "PAPER_CHECK_INCOMPLETE", lead, accepting(manager, lead), "documentType");
	}

	/** Somebody read a list that is no longer current: that is said before anything about the paper they saw. */
	@Test
	void accept_replacedLetterOfAuthority_409() throws Exception {
		String lead = selectedHouse("Accept Replaced Letter").leadId();
		String phone = recordPhone();
		recordedLetter(lead, phone);
		Map<String, Object> seen = accepting(manager, lead);
		recorded(lead, NAME, phone);
		assertNotAccepted(409, "CONCURRENT_MODIFICATION", lead, seen);

		seen = accepting(manager, lead);
		recordedLetter(lead, phone);
		assertNotAccepted(409, "CONCURRENT_MODIFICATION", lead, seen);
	}

	private List<Object> phoneRefusals(String leadId) {
		return jdbc.queryForList("select party_id from inventory_access_logs where lead_id = ? and action = 'LANDLORD_PHONE_REFUSED'"
				+ " order by accessed_at, id", Object.class, leadId);
	}

	/** The landlord's number became a staff number: the same answer as at recording, and one row an hour (PL-26). */
	@Test
	void accept_phoneBecameStaff_refused() throws Exception {
		String lead = waiting("Accept Staff Phone").leadId();
		String record = partyOf(lead);
		String phone = (String) party(record).get("phone");
		Map<String, Object> body = accepting(manager, lead);
		becomesStaffPhone(phone);
		String text = record(selectedHouse("Accept Staff Phone Recording").leadId(), NAME, phone).body().path("message").asString();
		// A number that this user gave on the lead in the same hour takes no other row's place
		jdbc.update("insert into inventory_access_logs (user_id, lead_id, action, accessed_at) values (?, ?, 'LANDLORD_PHONE_REFUSED', ?)",
				manager.userId(), lead, Timestamp.from(Instant.now().minusSeconds(600)));

		for (int i = 0; i < 2; i++) {
			Result answer = assertNotAccepted(400, "LANDLORD_CONTACT_NOT_ACCEPTED", lead, body, "phone");
			assertEquals(text, answer.body().path("message").asString());
			assertFalse(answer.rawBody().contains(phone.substring(3)), answer.rawBody());
		}

		assertEquals(Arrays.asList(null, record), phoneRefusals(lead));
		assertEquals(1, checkContextOk(manager, lead).path("signals").path("staffPhonesRefusedOnLead").asLong());
		assertNotAccepted(admin, 400, "LANDLORD_CONTACT_NOT_ACCEPTED", lead, body, "phone");
		assertEquals(Arrays.asList(null, record, record), phoneRefusals(lead), "another checker, another row");
		hourPasses(lead);
		assertNotAccepted(400, "LANDLORD_CONTACT_NOT_ACCEPTED", lead, body, "phone");
		assertEquals(4, phoneRefusals(lead).size());
	}

	@Test
	void accept_staffAnswerMissing_refused() throws Exception {
		String lead = waiting("Accept No Staff Answer").leadId();
		Map<String, Object> body = accepting(manager, lead);
		ports.staffContact(LandlordTestPorts.Mode.LEAVES_OUT);

		assertNotAccepted(400, "LANDLORD_CONTACT_NOT_ACCEPTED", lead, body, "phone");
		assertEquals(List.of(partyOf(lead)), phoneRefusals(lead));
	}

	@Test
	void accept_phoneLogFails_same400() throws Exception {
		String lead = waiting("Accept Phone Log").leadId();
		Map<String, Object> body = accepting(manager, lead);
		becomesStaffPhone((String) party(partyOf(lead)).get("phone"));

		whileLogFails("LANDLORD_PHONE_REFUSED", () -> assertNotAccepted(400, "LANDLORD_CONTACT_NOT_ACCEPTED", lead, body, "phone"));

		assertEquals(List.of(), phoneRefusals(lead));
	}

	@Test
	void accept_typedPhoneDiffers_409() throws Exception {
		String lead = waiting("Accept Phone Differs").leadId();
		Map<String, Object> body = accepting(manager, lead);
		paperOwners().phone(partyOf(lead), recordPhone());

		assertNotAccepted(409, "LANDLORD_PHONE_DIFFERS", lead, body);
	}

	/** Without a number there is nothing to ask about it. */
	@Test
	void accept_recordWithoutPhone_409() throws Exception {
		String lead = waiting("Accept No Phone").leadId();
		Map<String, Object> body = accepting(manager, lead);
		paperOwners().phone(partyOf(lead), null);
		int asked = ports.staffContactCalls();

		assertNotAccepted(409, "LANDLORD_PHONE_DIFFERS", lead, body);
		assertEquals(asked, ports.staffContactCalls());
	}

	@Test
	void accept_duringRecheck_409() throws Exception {
		String lead = waiting("Accept Recheck").leadId();
		Map<String, Object> body = accepting(manager, lead);
		paperOwners().recheck(partyOf(lead), Instant.now());

		assertNotAccepted(409, "LANDLORD_RECHECK_PENDING", lead, body);
	}

	@Test
	void accept_gateClosed_409() throws Exception {
		String onHold = waiting("Accept On Hold").leadId();
		hold(onHold);
		assertFalse(checkContextOk(manager, onHold).path("gateReady").asBoolean(true));
		assertRefused(409, "INTAKE_GATE_FAILED", accept(manager, onHold, accepting(manager, onHold)));
		assertEquals("REQUIRED", evidenceInForce(onHold).get("owner_check"));

		String closed = waiting("Accept Closed").leadId();
		Map<String, Object> body = accepting(manager, closed);
		close(closed);
		assertNotAccepted(409, "INTAKE_STATE", closed, body);

		Passed result = house(unique("Accept Closed Result"));
		waitingOnPaperResult(result);
		close(result.leadId());
		assertRefused(409, "INTAKE_GATE_FAILED", accept(manager, result.leadId(), accepting(manager, result.leadId())));
		assertEquals("REQUIRED", evidenceInForce(result.leadId()).get("owner_check"));
	}

	@Test
	void accept_staleVersions_409() throws Exception {
		String lead = waiting("Accept Stale").leadId();
		String older = proofInForce(lead);
		recorded(lead, NAME, (String) party(partyOf(lead)).get("phone"));
		Map<String, Object> body = accepting(manager, lead);

		assertNotAccepted(409, "CONCURRENT_MODIFICATION", lead, with(body, "proofId", older));
		for (String version : List.of("expectedVersion", "landlordVersion")) {
			for (int step : List.of(-1, 1)) {
				assertNotAccepted(409, "CONCURRENT_MODIFICATION", lead, with(body, version, (Long) body.get(version) + step));
			}
		}
		SurveyApiTestSupport.ok(accept(manager, lead, body));
		assertNotAccepted(409, "INTAKE_STATE", lead, body);
	}

	/** What the evidence was recorded for is no longer what the lead stands on. */
	@Test
	void accept_newScopeCycleSurvey_dead() throws Exception {
		Passed parts = fixture.parts(leader, sale, "WHOLE_BUILDING", unique("Accept New Scope"), "P101", "P102");
		selected(parts.leadId(), List.of(parts.spaceIds().getFirst()));
		recorded(parts.leadId(), NAME, recordPhone());
		Map<String, Object> scope = accepting(manager, parts.leadId());
		selected(parts.leadId(), List.of(parts.spaceIds().getLast()));
		assertNotAccepted(409, "INTAKE_STATE", parts.leadId(), scope);

		String cycle = waiting("Accept New Cycle").leadId();
		Map<String, Object> cycleBody = accepting(manager, cycle);
		jdbc.update("update owner_leads set intent_cycle = intent_cycle + 1 where id = ?", cycle);
		assertNotAccepted(409, "INTAKE_STATE", cycle, cycleBody);

		Passed survey = waiting("Accept New Survey");
		Map<String, Object> surveyBody = accepting(manager, survey.leadId());
		fixture.requalify(leader, survey.checklistId(), "OTHER");
		fixture.revisit(leader, sale, survey.leadId(), "WHOLE", "HOUSE", unique("Accept New Survey"), "A1");
		assertNotAccepted(409, "INTAKE_STATE", survey.leadId(), surveyBody);
	}

	@Test
	void accept_nameNotMatching_400() throws Exception {
		String lead = waiting("Accept Name Differs").leadId();

		assertNotAccepted(400, "PAPER_CHECK_INCOMPLETE", lead, with(accepting(manager, lead), "nameMatchesPaper", false), "nameMatchesPaper");
	}

	@Test
	void accept_futureTime_400() throws Exception {
		String lead = waiting("Accept Future").leadId();

		assertNotAccepted(400, "PAPER_CHECK_INCOMPLETE", lead,
				with(accepting(manager, lead), "contactedAt", Instant.now().plusSeconds(600).toString()), "contactedAt");
	}

	/** Times that ISO can write and that no call had. */
	@Test
	void accept_timeOutOfRange_400() throws Exception {
		String lead = waiting("Accept Time Range").leadId();
		Map<String, Object> body = accepting(manager, lead);

		for (String time : List.of("1999-12-31T23:59:59Z", "-5000-01-01T00:00:00Z")) {
			assertNotAccepted(400, "VALIDATION_FAILED", lead, with(body, "contactedAt", time), "contactedAt");
		}
		assertNotAccepted(400, "PAPER_CHECK_INCOMPLETE", lead, with(body, "contactedAt", "+12000-01-01T00:00:00Z"), "contactedAt");
		SurveyApiTestSupport.ok(accept(manager, lead, with(body, "contactedAt", "2000-01-01T00:00:00Z")));
	}

	/** No field of the body is wrong: the context says why (P4-D17). */
	@Test
	void accept_leadPhoneUnanswered_400() throws Exception {
		String lead = waiting("Accept No Lead Phone").leadId();
		JsonNode context = checkContextOk(manager, lead);
		ports.leadPhone(LandlordTestPorts.Mode.LEAVES_OUT);

		assertNotAccepted(400, "PAPER_CHECK_INCOMPLETE", lead, meeting(context));
		assertNotAccepted(400, "PAPER_CHECK_INCOMPLETE", lead, call(context, "LANDLORD", "ORIGINAL_DOCUMENT_PHONE", "LANDLORD_PHONE"));
	}

	/** The meeting was at this time; everything else is as an acceptance has to be. */
	private Map<String, Object> metAt(String leadId, Instant at) throws Exception {
		return with(accepting(manager, leadId), "contactedAt", at.toString());
	}

	/** A meeting before the stop, or at its very moment, accepts nothing; one after it does. */
	private void assertAcceptedAfter(Instant stop, String leadId) throws Exception {
		for (Instant early : List.of(stop.minusSeconds(60), stop.minus(1, ChronoUnit.MICROS), stop)) {
			assertNotAccepted(400, "PAPER_CHECK_INCOMPLETE", leadId, metAt(leadId, early), "contactedAt");
		}
		SurveyApiTestSupport.ok(accept(manager, leadId, metAt(leadId, stop.plus(1, ChronoUnit.MICROS))));
		assertEquals("CHECKED", blockOk(sale, leadId).path("paperOwner").path("state").asString());
	}

	private static Instant anHourAgo() {
		return Instant.now().minusSeconds(3600).truncatedTo(ChronoUnit.MICROS);
	}

	@Test
	void accept_afterStop_laterCallOnly() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Instant stop = anHourAgo();
		Instant called = stop.minusSeconds(3600);

		String phone = recordPhone();
		Passed withdrawn = house(unique("Accept Withdrawn Result"));
		onAccountPath(() -> createdHouse(withdrawn, owner()));
		paper.withdraw(paper.paperResult(withdrawn.leadId(), paper.record(phone), called), stop);
		recorded(withdrawn.leadId(), NAME, phone);
		assertAcceptedAfter(stop, withdrawn.leadId());

		TwoLeads home = twoLeadsOneHome("Accept Corrected Elsewhere", called);
		paper.correct(home.secondProof(), stop);
		recorded(home.first().leadId(), NAME, home.phone());
		assertAcceptedAfter(stop, home.first().leadId());

		String stoppedPhone = recordPhone();
		String stopped = selectedHouse("Accept Stopped").leadId();
		paper.stopAll(paper.record(stoppedPhone), stopped, stop);
		recorded(stopped, NAME, stoppedPhone);
		assertAcceptedAfter(stop, stopped);

		Passed account = house(unique("Accept After Account"));
		Instant byAccount = withdrawnByAccount(account);
		recorded(account.leadId(), NAME, recordPhone());
		assertAcceptedAfter(byAccount, account.leadId());
	}

	/** Another home of the landlord was withdrawn: that is no stop of a lead that has nothing to do with it. */
	@Test
	void accept_anotherHomeWithdrawn_earlierCallOk() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Instant stop = anHourAgo();
		String phone = recordPhone();
		String elsewhere = paper.accepted(intakeId(selectedHouse("Accept Elsewhere").leadId()), paper.record(phone),
				stop.minusSeconds(3600));
		paper.withdraw(elsewhere, stop);
		String lead = selectedHouse("Accept Beside").leadId();
		recorded(lead, NAME, phone);

		SurveyApiTestSupport.ok(accept(manager, lead, metAt(lead, stop.minusSeconds(60))));
	}

	/** It died with the stop: no call accepts it, whether or not the landlord is in use again; it can only be refused. */
	@Test
	void accept_evidenceOfAnEarlierStop_409() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String lead = waiting("Accept Died With The Stop").leadId();
		String party = partyOf(lead);
		paper.stopAll(party, lead, anHourAgo());
		assertNotAccepted(409, "INTAKE_STATE", lead, accepting(manager, lead));
		paper.active(party);
		assertNotAccepted(409, "INTAKE_STATE", lead, accepting(manager, lead));

		assertEquals("REFUSED", paperRefused(manager, lead, "OUT_OF_SCOPE").path("paperOwner").path("state").asString());
	}

	@Test
	void accept_callBeforeAccountWithdrawal_refused() throws Exception {
		Passed passed = house(unique("Accept Before Account"));
		Instant stop = withdrawnByAccount(passed);
		recorded(passed.leadId(), NAME, recordPhone());

		assertNotAccepted(400, "PAPER_CHECK_INCOMPLETE", passed.leadId(), metAt(passed.leadId(), stop.minusSeconds(60)), "contactedAt");
	}

	/** The lead never had a home: the withdrawal that staff recorded on it is what stops it. */
	@Test
	void accept_callBeforeWithdrawal_leadWithoutResult_refused() throws Exception {
		Instant stop = anHourAgo();
		String lead = selectedHouse("Accept Before Withdrawal").leadId();
		paperOwners().withdrawalRecorded(intakeId(lead), stop);
		recorded(lead, NAME, recordPhone());

		assertAcceptedAfter(stop, lead);
	}

	/** One acceptance after the stop brings the landlord back into use, and no other evidence with them. */
	@Test
	void accept_afterLandlordStop_recordActive_othersStayDead() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Instant stop = anHourAgo();
		TwoLeads home = twoLeadsOneHome("Accept Others Dead", stop.minusSeconds(3600));
		String waitsElsewhere = selectedHouse("Accept Waits Elsewhere").leadId();
		recorded(waitsElsewhere, NAME, home.phone());
		String lead = selectedHouse("Accept Comes Back").leadId();
		paper.stopAll(home.party(), lead, stop);
		assertEquals("STOPPED", blockOk(sale, home.first().leadId()).path("paperOwner").path("state").asString());

		recorded(lead, NAME, home.phone());
		SurveyApiTestSupport.ok(accept(manager, lead, metAt(lead, stop.plusSeconds(60))));

		assertEquals("ACTIVE", party(home.party()).get("state"));
		assertEquals(1, party(home.party()).get("stops"));
		assertEquals("CHECKED", blockOk(sale, lead).path("paperOwner").path("state").asString());
		for (Passed other : List.of(home.first(), home.second())) {
			JsonNode block = blockOk(sale, other.leadId());
			assertEquals("PROPERTY_PAUSED", block.path("paperOwner").path("state").asString());
			assertTrue(block.path("readiness").path("reasons").toString().contains("OWNER_NOT_CONFIRMED"), block.toString());
		}
		assertNotAccepted(409, "INTAKE_STATE", waitsElsewhere, accepting(manager, waitsElsewhere));
	}

	@Test
	void accept_portThrows_storesNothing() throws Exception {
		String lead = waiting("Accept Port Fails").leadId();
		Map<String, Object> body = accepting(manager, lead);
		List<Object> before = storedOf(lead);
		for (Runnable failure : List.<Runnable>of(() -> ports.visitor(LandlordTestPorts.Mode.FAILS),
				() -> ports.leadPhone(LandlordTestPorts.Mode.FAILS), () -> ports.staffContact(LandlordTestPorts.Mode.FAILS))) {
			failure.run();
			assertEquals(500, accept(manager, lead, body).status());
			ports.reset();
		}
		assertEquals(before, storedOf(lead));
		assertEquals(Map.of(READ, 1), checkRows(lead));
		SurveyApiTestSupport.ok(accept(manager, lead, body));
	}

	/** Evidence of another lead is unknown here, also to somebody who recorded it there: no denial speaks of it. */
	@Test
	void accept_otherLeadsProof_404() throws Exception {
		String lead = waiting("Accept Own").leadId();
		String elsewhere = proofInForce(waiting("Accept Foreign").leadId());
		Map<String, Object> body = accepting(manager, lead);

		assertNotAccepted(404, "NOT_FOUND", lead, with(body, "proofId", elsewhere));
		assertNotAccepted(404, "NOT_FOUND", lead, with(body, "proofId", UNKNOWN_ID));
		recordedBy(elsewhere, manager);
		assertNotAccepted(404, "NOT_FOUND", lead, with(body, "proofId", elsewhere));
		assertEquals(Map.of(READ, 1), checkRows(lead));
	}

	@Test
	void accept_excludedCaller_403_logged() throws Exception {
		String lead = waiting("Accept Excluded").leadId();
		Map<String, Object> body = accepting(manager, lead);
		TestUser worker = staff("Accept Worker", "SALES_MANAGER");
		workedOn(lead, worker);

		assertNotAccepted(worker, 403, "OWNER_CHECK_NOT_ALLOWED", lead, body);
		assertNotAccepted(worker, 403, "OWNER_CHECK_NOT_ALLOWED", lead, body);

		assertEquals(Map.of(DENIED, 1, READ, 1), checkRows(lead));
		assertEquals(partyOf(lead), jdbc.queryForObject("select party_id from inventory_access_logs where lead_id = ? and action = ?",
				String.class, lead, DENIED));
	}

	@Test
	void accept_denialLogFails_same403() throws Exception {
		String lead = waiting("Accept Denial Log").leadId();
		Map<String, Object> body = accepting(manager, lead);
		TestUser worker = staff("Accept Worker", "SALES_MANAGER");
		workedOn(lead, worker);

		whileLogFails(DENIED, () -> assertNotAccepted(worker, 403, "OWNER_CHECK_NOT_ALLOWED", lead, body));

		assertEquals(Map.of(READ, 1), checkRows(lead));
	}

	// ==================== who may check (spec 5.2), on every path ====================

	/** The caller is refused on every path as somebody who had a part in it. */
	private void assertMayNotCheck(TestUser caller, String leadId) throws Exception {
		for (Map.Entry<String, CheckCall> path : checkPaths().entrySet()) {
			Result answer = path.getValue().send(caller, leadId, proofInForce(leadId));
			assertEquals("OWNER_CHECK_NOT_ALLOWED", answer.body().path("code").asString(), path.getKey() + " " + answer.rawBody());
			assertEquals(403, answer.status(), path.getKey());
		}
	}

	/** The caller gets past the rule on every path: to the context, and to the versions of a command, which are wrong. */
	private void assertMayCheck(TestUser caller, String leadId) throws Exception {
		for (Map.Entry<String, CheckCall> path : checkPaths().entrySet()) {
			Result answer = path.getValue().send(caller, leadId, proofInForce(leadId));
			assertTrue(answer.status() == 200 || answer.status() == 409, path.getKey() + " " + answer.rawBody());
		}
	}

	@Test
	void check_byRoleAndExclusion() throws Exception {
		Passed passed = waiting("Check Exclusion");
		String lead = passed.leadId();
		assertMayCheck(manager, lead);
		assertMayCheck(admin, lead);

		TestUser assignee = staff("Check Assignee", "SALE_LEADER", "SALES_MANAGER");
		assertMayCheck(assignee, lead);
		fixture.checklists().reassign(leader, lead, assignee);
		assertMayNotCheck(assignee, lead);
		fixture.checklists().reassign(leader, lead, sale);
		assertMayNotCheck(assignee, lead);

		TestUser surveyor = staff("Check Surveyor", "SALES_MANAGER");
		jdbc.update("update survey_checklist_submissions set visit_performed_by = ? where checklist_id = ?", surveyor.userId(),
				passed.checklistId());
		assertMayNotCheck(surveyor, lead);

		TestUser actor = staff("Check Actor", "ADMIN");
		workedOn(lead, actor);
		assertMayNotCheck(actor, lead);

		TestUser recorder = staff("Check Recorder", "SALES_MANAGER");
		recordedBy(proofInForce(lead), recorder);
		assertMayNotCheck(recorder, lead);

		TestUser typer = staff("Check Typer", "SALES_MANAGER");
		for (String column : List.of("name_by_user_id", "phone_by_user_id")) {
			jdbc.update("update landlord_parties set " + column + " = ? where id = ?", typer.userId(), partyOf(lead));
			assertMayNotCheck(typer, lead);
			jdbc.update("update landlord_parties set checked_at = now() where id = ?", partyOf(lead));
			assertMayCheck(typer, lead);
			jdbc.update("update landlord_parties set checked_at = null, " + column + " = ? where id = ?", sale.userId(), partyOf(lead));
		}
		assertMayCheck(manager, lead);
	}

	/** Whoever made the survey that the lead stood on before knows the house too (BR-26). */
	@Test
	void check_earlierSurveyor_403() throws Exception {
		Passed first = selectedHouse("Check Earlier Surveyor");
		TestUser visitor = staff("Check Earlier Visitor", "SALES_MANAGER");
		jdbc.update("update survey_checklist_submissions set visit_performed_by = ? where checklist_id = ?", visitor.userId(),
				first.checklistId());
		fixture.requalify(leader, first.checklistId(), "OTHER");
		Passed second = fixture.revisit(leader, sale, first.leadId(), "WHOLE", "HOUSE", unique("Check Earlier Surveyor"), "A1");
		selected(second.leadId(), second.spaceIds());
		recorded(second.leadId(), NAME, recordPhone());

		assertMayNotCheck(visitor, second.leadId());
		assertMayCheck(manager, second.leadId());
	}

	@Test
	void check_visitorsUnknown_403() throws Exception {
		String lead = waiting("Check Visitors Unknown").leadId();
		ports.visitor(LandlordTestPorts.Mode.LEAVES_OUT);

		assertMayNotCheck(manager, lead);
	}

	/** A colleague who sends the same values again frees nobody, until somebody else has accepted them. */
	@Test
	void check_afterSameValuesSentAgain_403() throws Exception {
		Passed passed = waiting("Check Same Values");
		String lead = passed.leadId();
		String phone = (String) party(partyOf(lead)).get("phone");
		TestUser recorder = staff("Check First Recorder", "SALES_MANAGER");
		recordedBy(proofInForce(lead), recorder);
		recorded(lead, NAME, phone);

		assertMayNotCheck(recorder, lead);

		String accepted = accepted(admin, lead).path("paperOwner").path("state").asString();
		assertEquals("CHECKED", accepted);
		assertMayCheck(recorder, lead);
		jdbc.update("update inventory_owner_proofs set cancelled_at = now(), cancelled_by_user_id = ?, cancel_basis = 'Wrong person',"
				+ " voided_at = now() where id = ?", admin.userId(), proofInForce(lead));
		recorded(lead, NAME, phone);
		assertMayNotCheck(recorder, lead);
	}

	/** The home on paper names the evidence it was made with, whatever is recorded and checked on the lead afterwards. */
	@Test
	void noCommand_writesProofIdOfACompletedRow() throws Exception {
		Passed passed = house(unique("Completed Proof Id"));
		String named = waitingOnPaperResult(passed);
		String lead = passed.leadId();
		String phone = (String) evidenceInForce(lead).get("typed_phone");
		assertNamed(named, lead);
		assertEquals("REFUSED", paperRefused(manager, lead, "OTHER").path("paperOwner").path("state").asString());
		assertNamed(named, lead);
		recorded(lead, NAME, phone);
		assertNamed(named, lead);
		accepted(manager, lead);
		assertNamed(named, lead);
		assertRefused(409, "INTAKE_STATE", cancelPaper(manager, lead, cancellation(checkContextOk(manager, lead))));
		assertNamed(named, lead);

		String accepted = proofInForce(lead);
		assertNotEquals(named, accepted);
		SurveyApiTestSupport.ok(api.post(sale, base(lead) + "/restoration", Map.of("expectedVersion", versionOf(sale, lead))));
		assertNamed(accepted, lead);

		Passed created = house(unique("Completed Proof Id Of A Completion"));
		acceptedEvidence(created, NAME, recordPhone());
		readyToComplete(created);
		assertNull(intakeRow(created.leadId()).get("proof_id"));
		completed(created.leadId());
		assertNamed(proofInForce(created.leadId()), created.leadId());
	}

	private void assertNamed(String proofId, String leadId) {
		assertEquals(proofId, intakeRow(leadId).get("proof_id"));
		assertEquals(0, count("select count(*) from inventory_intakes i join inventory_owner_proofs p on p.id = i.proof_id where i.id = ?"
				+ " and i.status = 'COMPLETED' and p.party_id is not null and (p.owner_check <> 'DONE' or p.cancelled_at is not null)",
				intakeId(leadId)));
	}

	/** The contact that a typer may check, because somebody else verified it, is unverified again once that check is cancelled. */
	@Test
	void check_typerAfterOtherAcceptanceCancelled_403() throws Exception {
		String phone = recordPhone();
		String checked = selectedHouse("Check Typer Checked").leadId();
		recorded(checked, NAME, phone);
		String lead = selectedHouse("Check Typer Again").leadId();
		recorded(lead, NAME, phone);
		TestUser typer = staff("Check Typer Again", "SALES_MANAGER");
		jdbc.update("update landlord_parties set phone_by_user_id = ? where id = ?", typer.userId(), partyOf(lead));
		assertMayNotCheck(typer, lead);
		accepted(manager, checked);
		assertMayCheck(typer, lead);

		paperCancelled(manager, checked);

		assertMayNotCheck(typer, lead);
		assertMayCheck(manager, lead);
	}

	/** An account's confirmation has its own check. */
	@Test
	void check_accountProof_409() throws Exception {
		Passed passed = house(unique("Check Account Proof"));
		onAccountPath(() -> proved(passed, owner()));
		String proof = proofIdOf(passed.leadId());

		for (Result answer : List.of(accept(manager, passed.leadId(), meeting(proof, 0, 0)),
				refusePaper(manager, passed.leadId(), refusal(proof, "OTHER", 0)),
				cancelPaper(manager, passed.leadId(), cancellation(proof, 0, 0)))) {
			assertRefused(409, "OWNER_PATH_CLOSED", answer);
		}
		assertEquals(Map.of(), checkRows(passed.leadId()));
	}

	/** Who made the record is never independent of it, also after others have checked it (PL-22). */
	@Test
	void check_creatorAlways_403() throws Exception {
		String phone = recordPhone();
		String record = paperOwners().record(phone);
		TestUser creator = staff("Check Creator", "ADMIN");
		jdbc.update("update landlord_parties set created_by_user_id = ? where id = ?", creator.userId(), record);
		String lead = selectedHouse("Check Creator").leadId();
		recorded(lead, NAME, phone);

		assertMayNotCheck(creator, lead);
		assertMayCheck(manager, lead);
	}

	// ==================== after a withdrawal: is the home still to be let ====================

	/** A home of this landlord whose lead withdrew it; new evidence waits on that lead when asked for. */
	private record Stopped(String leadId, String home) {
	}

	private Stopped stoppedHome(String text, String phone, boolean recordedAgain) throws Exception {
		Passed passed = house(unique(text));
		String home = completedOnPaper(passed, NAME, phone).path("propertyId").asString();
		homeWithdrawn(sale, passed.leadId());
		if (recordedAgain) {
			recorded(passed.leadId(), NAME, phone);
		}
		return new Stopped(passed.leadId(), home);
	}

	/** A meeting just now, with this answer about a stopped home; null leaves a field out. */
	private Map<String, Object> metNow(String leadId, String codeOrNull, Boolean stillWantedOrNull) throws Exception {
		Map<String, Object> body = metAt(leadId, Instant.now());
		body.remove("stillWantsAdvertising");
		if (codeOrNull != null) {
			body.put("stoppedPropertyCode", codeOrNull);
		}
		if (stillWantedOrNull != null) {
			body.put("stillWantsAdvertising", stillWantedOrNull);
		}
		return body;
	}

	private void assertIncomplete(String leadId, String codeOrNull, Boolean stillWantedOrNull, String... fields) throws Exception {
		assertNotAccepted(400, "PAPER_CHECK_INCOMPLETE", leadId, metNow(leadId, codeOrNull, stillWantedOrNull), fields);
	}

	/** An agreement on the unit of this home, for as long as the body runs. */
	private void whileAgreementOpen(String home, Callable<?> body) throws Exception {
		String agreement = AgreementFixture.insert(jdbc, ids, unitOf(home), AgreementFixture.FIXTURE_INTAKE, "ACTIVE", "ACTIVATED");
		try {
			body.call();
		} finally {
			AgreementFixture.delete(jdbc, List.of(agreement));
		}
	}

	@Test
	void accept_returnQuestion_eachRow() throws Exception {
		String phone = recordPhone();
		Stopped own = stoppedHome("Return Own", phone, true);
		String ownCode = homeCode(own.home());
		assertIncomplete(own.leadId(), null, null, "stillWantsAdvertising");
		assertIncomplete(own.leadId(), ownCode, true, "stoppedPropertyCode");
		assertIncomplete(own.leadId(), ownCode, null, "stoppedPropertyCode", "stillWantsAdvertising");

		String fresh = selectedHouse("Return Without Result").leadId();
		recorded(fresh, NAME, phone);
		Stopped anothers = stoppedHome("Return Of Another", recordPhone(), false);
		assertIncomplete(fresh, ownCode, null, "stillWantsAdvertising");
		for (String code : List.of(homeCode(anothers.home()), "SV-HOU-999999")) {
			Result unknown = assertNotAccepted(400, "PAPER_CHECK_INCOMPLETE", fresh, metNow(fresh, code, true), "stoppedPropertyCode");
			assertFalse(unknown.rawBody().contains(code), "neither answer says whether the home exists");
		}
		assertIncomplete(fresh, null, true, "stillWantsAdvertising");
		assertIncomplete(fresh, null, false, "stillWantsAdvertising");
		assertNotAccepted(400, "VALIDATION_FAILED", fresh, metNow(fresh, "SV-HOU-1'", true), "stoppedPropertyCode");
		// Paper for a home of which the landlord never spoke: nothing is asked, whatever else is stopped
		SurveyApiTestSupport.ok(accept(manager, fresh, metNow(fresh, null, null)));

		String links = selectedHouse("Return To Link").leadId();
		recorded(links, NAME, phone);
		SurveyApiTestSupport.ok(accept(manager, links, metNow(links, ownCode, true)));
		SurveyApiTestSupport.ok(accept(manager, own.leadId(), metNow(own.leadId(), null, true)));
	}

	/** The home is of no lead that waits, so what other leads built on it would go on against the landlord's word. */
	@Test
	void accept_noAdvertising_openAgreement_409() throws Exception {
		String phone = recordPhone();
		Stopped own = stoppedHome("Return Agreement", phone, true);
		String fresh = selectedHouse("Return Agreement Fresh").leadId();
		recorded(fresh, NAME, phone);
		whileAgreementOpen(own.home(), () -> {
			assertNotAccepted(409, "LANDLORD_AGREEMENT_OPEN", own.leadId(), metNow(own.leadId(), null, false));
			assertNotAccepted(409, "LANDLORD_AGREEMENT_OPEN", fresh, metNow(fresh, homeCode(own.home()), false));
			// Asked last: a call that is too early is named first
			assertNotAccepted(400, "PAPER_CHECK_INCOMPLETE", own.leadId(), with(metNow(own.leadId(), null, false), "contactedAt",
					Instant.now().minusSeconds(3600).toString()), "contactedAt");
			assertEquals("CHECKED", ok(accept(manager, own.leadId(), metNow(own.leadId(), null, true))));
			return null;
		});
	}

	private static String ok(Result answer) {
		SurveyApiTestSupport.ok(answer);
		return answer.body().path("paperOwner").path("state").asString();
	}

	/** Nobody could say whether an agreement runs: that reads as yes, and it is asked only about a "no". */
	@Test
	void accept_noAdvertising_agreementUnknown_409() throws Exception {
		Stopped own = stoppedHome("Return Unknown Agreement", recordPhone(), true);
		ports.agreement(LandlordTestPorts.Mode.LEAVES_OUT);

		assertNotAccepted(409, "LANDLORD_AGREEMENT_OPEN", own.leadId(), metNow(own.leadId(), null, false));
		SurveyApiTestSupport.ok(accept(manager, own.leadId(), metNow(own.leadId(), null, true)));
	}

	@Test
	void accept_noAdvertising_otherHome_ok() throws Exception {
		String phone = recordPhone();
		Stopped own = stoppedHome("Return No", phone, true);
		Stopped other = stoppedHome("Return Other Agreement", phone, false);

		whileAgreementOpen(other.home(), () -> ok(accept(manager, own.leadId(), metNow(own.leadId(), null, false))));

		assertPaperState("CHECKED", own.leadId());
	}

	@Test
	void accept_noAdvertising_noAgreement_ok() throws Exception {
		Stopped own = stoppedHome("Return No Agreement", recordPhone(), true);

		assertEquals("CHECKED", ok(accept(manager, own.leadId(), metNow(own.leadId(), null, false))));
	}

	/** The home goes on for the others by the later check of the second lead; the first one's own word is still to be heard. */
	@Test
	void accept_ownHome_askedAfterAnothersCheck() throws Exception {
		TwoLeads home = twoLeadsOneHome("Return Behind Another", anHourAgo().minusSeconds(3600));
		String first = home.first().leadId();
		String second = home.second().leadId();
		homeWithdrawn(sale, first);
		recorded(second, NAME, home.phone());
		assertIncomplete(second, null, null, "stillWantsAdvertising");
		SurveyApiTestSupport.ok(accept(manager, second, metNow(second, null, true)));

		recorded(first, NAME, home.phone());

		assertIncomplete(first, null, null, "stillWantsAdvertising");
		SurveyApiTestSupport.ok(accept(manager, first, metNow(first, null, true)));
	}

	/** The lead has no home yet, so the script asks and no field answers (paper-owner PL-31). */
	@Test
	void accept_accountsWithdrawalOnly_noField() throws Exception {
		Passed passed = house(unique("Return Account Only"));
		withdrawnByAccount(passed);
		recorded(passed.leadId(), NAME, recordPhone());

		assertIncomplete(passed.leadId(), null, true, "stillWantsAdvertising");
		SurveyApiTestSupport.ok(accept(manager, passed.leadId(), metNow(passed.leadId(), null, null)));
	}

	/** What is kept of a check is fixed, and this answer is not in it: a "yes" and a "no" leave the same rows. */
	@Test
	void accept_returnAnswer_storedNowhere() throws Exception {
		List<List<Object>> stored = new ArrayList<>();
		for (boolean stillWanted : List.of(true, false)) {
			Stopped own = stoppedHome("Return Stored " + stillWanted, recordPhone(), true);
			String proof = proofInForce(own.leadId());
			String party = partyOf(own.leadId());
			int events = count("select count(*) from inventory_intake_events e join inventory_intakes i on i.id = e.intake_id"
					+ " where i.lead_id = ?", own.leadId());
			SurveyApiTestSupport.ok(accept(manager, own.leadId(), metNow(own.leadId(), null, stillWanted)));

			Map<String, Object> row = new TreeMap<>(proofRow(proof));
			row.keySet().removeIf(column -> column.endsWith("_id") || column.endsWith("_at") || column.equals("id")
					|| column.equals("scope_hash") || column.equals("file_reference"));
			Map<String, Object> history = new TreeMap<>(jdbc.queryForMap("select * from landlord_party_history where party_id = ?"
					+ " order by occurred_at desc, id desc limit 1", party));
			history.keySet().removeIf(column -> column.endsWith("_id") || column.endsWith("_at") || column.equals("id"));
			stored.add(List.of(row, history, count("select count(*) from inventory_intake_events e join inventory_intakes i"
					+ " on i.id = e.intake_id where i.lead_id = ?", own.leadId()) - events));
		}
		assertEquals(stored.getFirst(), stored.getLast());
	}

	/** Whoever asked the questions of an earlier script did not ask about the home. */
	@Test
	void accept_oldQuestionVersion_400() throws Exception {
		String lead = waiting("Return Old Questions").leadId();

		assertNotAccepted(400, "VALIDATION_FAILED", lead, with(accepting(manager, lead), "questionVersion", "landlord-check-2026-12"),
				"questionVersion");
	}

	/** The homes that a check may be about, for a lead that has none of its own; and the own one of a lead that has. */
	@Test
	void context_returnAfterWithdrawal_codes() throws Exception {
		String phone = recordPhone();
		String fresh = selectedHouse("Return Context").leadId();
		recorded(fresh, NAME, phone);
		assertReturn(false, List.of(), fresh);

		Stopped first = stoppedHome("Return Context First", phone, true);
		Stopped second = stoppedHome("Return Context Second", phone, false);
		Passed standing = house(unique("Return Context Standing"));
		completedOnPaper(standing, NAME, phone);
		stoppedHome("Return Context Stranger", recordPhone(), false);

		assertReturn(false, List.of(homeCode(first.home()), homeCode(second.home())), fresh);
		assertReturn(true, List.of(), first.leadId());

		SurveyApiTestSupport.ok(accept(manager, first.leadId(), metNow(first.leadId(), null, true)));
		assertReturn(false, List.of(homeCode(second.home())), fresh);
	}

	private void assertReturn(boolean ownHome, List<String> codes, String leadId) throws Exception {
		JsonNode asked = checkContextOk(manager, leadId).path("returnAfterWithdrawal");
		assertEquals(ownHome, asked.path("ownHome").asBoolean(!ownHome), asked.toString());
		List<String> shown = new ArrayList<>();
		asked.path("stoppedPropertyCodes").forEach(code -> shown.add(code.asString()));
		assertEquals(codes, shown);
	}
}
