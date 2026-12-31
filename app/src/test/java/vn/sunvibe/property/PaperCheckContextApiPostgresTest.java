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
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * What a checker reads about earlier stops before they call a landlord, and about the lead's other evidence (property-create
 * paper-owner spec 7.2). Needs Docker.
 */
class PaperCheckContextApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Trước";

	@Override
	String phonePrefix() {
		return "0998";
	}

	private static Instant anHourAgo() {
		return Instant.now().minusSeconds(3600).truncatedTo(ChronoUnit.MICROS);
	}

	/** Null when the field is null; a missing field fails. */
	private static Instant time(JsonNode context, String field) {
		assertTrue(context.has(field), field);
		return context.path(field).isNull() ? null : Instant.parse(context.path(field).asString());
	}

	/** A selected house of this landlord with evidence that waits. */
	private String waiting(String text, String phone) throws Exception {
		String lead = selectedHouse(text).leadId();
		recorded(lead, NAME, phone);
		return lead;
	}

	private void assertStops(Instant earliest, Instant onAnyHome, String leadId) throws Exception {
		JsonNode context = checkContextOk(manager, leadId);
		assertEquals(earliest, time(context, "earliestContactAfter"));
		assertEquals(onAnyHome, time(context, "latestStopOnAnyHome"));
	}

	@Test
	void context_earliestContact_eachSource() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Instant stop = anHourAgo();
		Instant called = stop.minusSeconds(3600);

		String phone = recordPhone();
		String party = paper.record(phone);
		String nothing = waiting("Context No Stop", phone);
		assertStops(null, null, nothing);

		String ofLead = waiting("Context Lead Stop", recordPhone());
		paper.withdrawalRecorded(intakeId(ofLead), stop);
		assertStops(stop, null, ofLead);

		Passed account = house(unique("Context Account Stop"));
		Instant byAccount = withdrawnByAccount(account);
		recorded(account.leadId(), NAME, recordPhone());
		assertStops(byAccount, null, account.leadId());

		TwoLeads home = twoLeadsOneHome("Context Home Stop", called);
		paper.withdraw(home.secondProof(), stop);
		recorded(home.first().leadId(), NAME, home.phone());
		assertStops(stop, null, home.first().leadId());
		// A lead that can still link to that home has not stopped, and reads when the home did; a correction stops it again
		String mayLink = waiting("Context May Link", home.phone());
		assertStops(null, stop, mayLink);
		paper.correct(home.firstProof(), stop.plusSeconds(60));
		assertStops(null, stop.plusSeconds(60), mayLink);

		paper.stopAll(party, nothing, stop);
		recorded(nothing, NAME, phone);
		assertStops(stop, null, nothing);
		paper.withdrawalRecorded(intakeId(nothing), stop.plusSeconds(60));
		assertStops(stop.plusSeconds(60), null, nothing);
	}

	/** Of a lead's results on one home the latest counts: what an earlier one names stops nothing any more. */
	@Test
	void context_latestStopOnAnyHome_latestResultOnly() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Instant stop = anHourAgo();
		String phone = recordPhone();
		Passed passed = house(unique("Context Later Result"));
		completedOnPaper(passed, NAME, phone);
		String intake = intakeId(passed.leadId());
		String proof = proofInForce(passed.leadId());
		String record = partyOf(passed.leadId());
		String mayLink = waiting("Context Later Result Link", phone);
		paper.withdraw(proof, stop);
		assertStops(null, stop, mayLink);

		String later = paper.accepted(intake, record, stop.plusSeconds(60));
		assertEquals(1, copies(1, "inventory_intakes", "id = ?", "'id', 'LATER' || n, 'intake_no', 1000 + n, 'source_checklist_id',"
				+ " 'LATERSOURCE' || n, 'completed_at', now() + interval '1 minute', 'proof_id', '" + later + "'", intake));

		assertStops(null, null, mayLink);
	}

	/** Whoever checks learns that the account said no; whoever works or leads the lead does not (paper-owner PL-31). */
	@Test
	void context_accountWithdrawal_checkersOnly() throws Exception {
		Passed passed = house(unique("Context Account Said No"));
		String lead = passed.leadId();
		Instant at = withdrawnByAccount(passed);
		recorded(lead, NAME, recordPhone());

		JsonNode context = checkContextOk(manager, lead);

		assertEquals(at, time(context, "accountWithdrawnAt"));
		assertEquals(0, context.path("withdrawals").path("total").asInt(-1));
		assertEquals(403, checkContext(sale, lead).status());
		assertEquals(403, checkContext(leader, lead).status());
		for (TestUser reader : List.of(sale, leader)) {
			for (Result answer : List.of(block(reader, lead), landlord(reader, lead), withdrawals(reader, lead))) {
				SurveyApiTestSupport.ok(answer);
				assertFalse(answer.rawBody().contains("accountWithdrawnAt"), answer.rawBody());
				assertFalse(answer.rawBody().contains(at.truncatedTo(ChronoUnit.SECONDS).toString().replace("Z", "")), answer.rawBody());
			}
		}
	}

	/** The Sale wrote it down, so it is not the account's own word, although the account's confirmation ended with it. */
	@Test
	void context_staffWithdrewAccount_onlyStaffEntry() throws Exception {
		Passed passed = house(unique("Context Staff Said No"));
		String lead = passed.leadId();
		onAccountPath(() -> proved(passed, owner()));
		homeWithdrawn(sale, lead);
		recorded(lead, NAME, recordPhone());

		JsonNode context = checkContextOk(manager, lead);

		assertEquals(null, time(context, "accountWithdrawnAt"));
		JsonNode withdrawals = context.path("withdrawals");
		assertEquals(1, withdrawals.path("total").asInt());
		JsonNode entry = withdrawals.path("newest").path(0);
		assertEquals("PHONE_CALL", entry.path("channel").asString());
		assertEquals("LANDLORD", entry.path("informant").asString());
		assertFalse(entry.path("recordedByName").asString().isBlank());
		assertEquals(time(entry, "recordedAt"), time(context, "earliestContactAfter"));
	}

	@Test
	void context_stopped_ownEvidenceOnly() throws Exception {
		String phone = recordPhone();
		String party = paperOwners().record(phone);
		String lead = waiting("Context Stopped", phone);
		String elsewhere = selectedHouse("Context Stopped Elsewhere").leadId();
		assertStopped(false, false, lead);

		paperOwners().stopAll(party, elsewhere, anHourAgo());
		assertStopped(true, true, lead);

		recorded(lead, NAME, phone);
		assertStopped(false, true, lead);
		accepted(manager, lead);
		assertStopped(false, true, lead);

		paperOwners().stopAll(party, elsewhere, Instant.now());
		assertStopped(true, true, lead);
	}

	private void assertStopped(boolean stopped, boolean stoppedBefore, String leadId) throws Exception {
		JsonNode context = checkContextOk(manager, leadId);
		assertEquals(stopped, context.path("stopped").asBoolean(!stopped));
		assertEquals(stoppedBefore, context.path("landlordStoppedBefore").asBoolean(!stoppedBefore));
	}

	/** 251 more homes like the one that was withdrawn: the first 250 codes come, in their order. */
	@Test
	void context_stoppedHomes_bounded() throws Exception {
		String phone = recordPhone();
		Passed passed = house(unique("Context Many Homes"));
		String home = completedOnPaper(passed, NAME, phone).path("propertyId").asString();
		homeWithdrawn(sale, passed.leadId());
		String fresh = waiting("Context Many Homes Fresh", phone);
		String intake = intakeId(passed.leadId());
		try {
			copies(251, "properties", "id = ?", "'id', 'many-' || n, 'property_code', 'AA-AAA-' || (100000 + n), 'intake_id',"
					+ " 'MANYROW' || n", home);
			copies(251, "property_ownerships", "property_id = ?", "'id', 'MANYOWNER' || n, 'property_id', 'many-' || n", home);
			copies(251, "inventory_intakes", "id = ?", "'id', 'MANYROW' || n, 'intake_no', 1000 + n, 'source_checklist_id', 'MANYSOURCE' || n,"
					+ " 'result_property_id', 'many-' || n", intake);

			JsonNode codes = checkContextOk(manager, fresh).path("returnAfterWithdrawal").path("stoppedPropertyCodes");

			List<String> expected = new ArrayList<>();
			for (int number = 1; number <= 250; number++) {
				expected.add("AA-AAA-" + (100000 + number));
			}
			List<String> shown = new ArrayList<>();
			codes.forEach(code -> shown.add(code.asString()));
			assertEquals(expected, shown);
		} finally {
			jdbc.update("delete from inventory_intakes where id like 'MANYROW%'");
			jdbc.update("delete from property_ownerships where id like 'MANYOWNER%'");
			jdbc.update("delete from properties where id like 'many-%'");
		}
	}

	/** So many rows like this one, with these fields of their own; answers how many. */
	private int copies(int rows, String table, String condition, String fields, String id) {
		return jdbc.update("insert into " + table + " select (jsonb_populate_record(original, jsonb_build_object(" + fields
				+ "))).* from " + table + " original, generate_series(1, " + rows + ") n where " + condition, id);
	}

	/** The typed and the stored name are equal in both, and only the record in use keeps its name whatever the paper says. */
	@Test
	void context_recordInUse_sameNames() throws Exception {
		String phone = recordPhone();
		paperOwners().record(phone);
		String used = selectedHouse("Context In Use").leadId();
		recorded(used, "Record Holder", phone);
		String unused = waiting("Context Not In Use", recordPhone());

		for (Map.Entry<String, Boolean> lead : Map.of(used, true, unused, false).entrySet()) {
			JsonNode context = checkContextOk(manager, lead.getKey());
			assertFalse(context.path("nameDiffers").asBoolean(true));
			assertEquals(lead.getValue(), context.path("recordInUse").asBoolean(!lead.getValue()));
		}
	}

	private Result contextOf(TestUser caller, String leadId, String proofId) throws Exception {
		return api.get(caller, base(leadId) + "/paper-check-context?proofId=" + proofId);
	}

	/** Evidence waits while an acceptance that a stop ended is still there: it is listed, shown on demand, and cancelled so. */
	@Test
	void context_olderAcceptance_byProofId() throws Exception {
		String phone = recordPhone();
		String party = paperOwners().record(phone);
		String lead = selectedHouse("Context Older").leadId();
		String older = paperOwners().accepted(intakeId(lead), party, anHourAgo());
		assertEquals(0, checkContextOk(manager, lead).path("otherEvidence").size());
		paperOwners().stopAll(party, lead, Instant.now());
		recorded(lead, NAME, phone);
		String waits = proofInForce(lead);

		JsonNode latest = checkContextOk(manager, lead);

		assertEquals(waits, latest.path("proofId").asString());
		assertEquals(1, latest.path("otherEvidence").size(), latest.toString());
		JsonNode other = latest.path("otherEvidence").path(0);
		assertEquals(older, other.path("proofId").asString());
		assertTrue(other.path("accepted").asBoolean());
		assertTrue(other.path("onCurrentIntake").asBoolean());

		Result asked = contextOf(manager, lead, older);
		SurveyApiTestSupport.ok(asked);
		assertEquals(older, asked.body().path("proofId").asString());
		assertTrue(asked.body().path("accepted").asBoolean());
		assertEquals(waits, asked.body().path("otherEvidence").path(0).path("proofId").asString());
		assertFalse(asked.body().path("otherEvidence").path(0).path("accepted").asBoolean(true));
		SurveyApiTestSupport.ok(cancelPaper(manager, lead, cancellation(asked.body())));

		assertRefused(404, "NOT_FOUND", contextOf(manager, lead, older));
		assertEquals(0, checkContextOk(manager, lead).path("otherEvidence").size());
		SurveyApiTestSupport.ok(contextOf(manager, lead, waits));
	}

	@Test
	void context_proofIdOfAnotherLead_404() throws Exception {
		String phone = recordPhone();
		String lead = waiting("Context Own Evidence", phone);
		String foreign = proofInForce(waiting("Context Foreign Evidence", phone));
		String over = waiting("Context Refused Evidence", phone);
		String refused = proofInForce(over);
		paperRefused(manager, over, "OTHER");
		int before = accessRows(lead, READ);

		for (String proofId : List.of(foreign, UNKNOWN_ID, "%00", "A%00", "", "x".repeat(500))) {
			assertRefused(404, "NOT_FOUND", contextOf(manager, lead, proofId));
		}
		assertRefused(404, "NOT_FOUND", contextOf(manager, over, refused));

		assertEquals(before, accessRows(lead, READ));
	}

	/** A manager with a part in the lead is told so, whatever id they name; the attempts of one hour leave one row. */
	@Test
	void context_partInTheLead_403BeforeTheId() throws Exception {
		String lead = selectedHouse("Context Part In The Lead").leadId();
		recorded(lead, NAME, recordPhone());
		TestUser assignee = staff("Context Assignee", "SALES_MANAGER");
		jdbc.update("update owner_leads set assigned_user_id = ? where id = ?", assignee.userId(), lead);

		int before = accessRows(lead, DENIED);
		for (String proofId : List.of(UNKNOWN_ID, proofInForce(lead))) {
			assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", contextOf(assignee, lead, proofId));
			assertEquals(before + 1, accessRows(lead, DENIED));
		}
	}

	/** Who may check the newer evidence, but recorded the older one: independence is asked for the one that is named. */
	@Test
	void context_proofIdExcluded_403() throws Exception {
		String phone = recordPhone();
		String party = paperOwners().record(phone);
		String lead = selectedHouse("Context Excluded").leadId();
		String older = paperOwners().accepted(intakeId(lead), party, anHourAgo());
		TestUser recorder = staff("Context Recorder", "SALES_MANAGER");
		recordedBy(older, recorder);
		paperOwners().stopAll(party, lead, Instant.now());
		recorded(lead, NAME, phone);

		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", contextOf(recorder, lead, older));
		SurveyApiTestSupport.ok(contextOf(manager, lead, older));
		JsonNode latest = checkContextOk(recorder, lead);
		assertEquals(proofInForce(lead), latest.path("proofId").asString());
	}

	// ==================== a recheck of the contact (spec 4.6, 5.1, 7.2) ====================

	static final Set<String> OF_THE_CHECK = Set.of("gateReady", "stopped", "earliestContactAfter", "latestStopOnAnyHome",
			"accountWithdrawnAt", "withdrawals", "landlordStoppedBefore", "countingRefusalUsed", "boundByAnswer", "recordedAt",
			"typedName", "typedPhone", "nameDiffers", "phoneDiffers", "recordInUse", "nameAfterCheck", "leadPhoneUsable",
			"leadPhoneReason", "returnAfterWithdrawal", "signals", "refusals", "correction", "accountConfirmations");

	/** A lead whose evidence of a landlord of its own was accepted an hour ago. */
	private record Landlord(String leadId, String record, String proofId, String phone) {
	}

	private Landlord landlordOf(String text) throws Exception {
		String phone = recordPhone();
		String record = paperOwners().record(phone);
		return ofRecord(text, record, phone);
	}

	private Landlord ofRecord(String text, String record, String phone) throws Exception {
		String lead = selectedHouse(text).leadId();
		return new Landlord(lead, record, paperOwners().accepted(intakeId(lead), record, anHourAgo()), phone);
	}

	private Instant lastAt(Object record, String type) {
		return jdbc.queryForObject("select max(occurred_at) from landlord_party_history where party_id = ? and type = ?",
				Timestamp.class, record, type).toInstant();
	}

	private static Set<String> notNull(JsonNode context) {
		Set<String> fields = new TreeSet<>();
		for (String field : AcquisitionApiTestSupport.fieldNames(context)) {
			if (!context.path(field).isNull()) {
				fields.add(field);
			}
		}
		return fields;
	}

	private static void assertLeadPhone(boolean usable, String reasonOrNull, JsonNode recheck) {
		assertEquals(usable, recheck.path("leadPhoneUsable").asBoolean(!usable), recheck.toString());
		assertEquals(reasonOrNull, recheck.path("leadPhoneReason").isNull() ? null : recheck.path("leadPhoneReason").asString());
	}

	@Test
	void context_recheck_whatItNeeds() throws Exception {
		Landlord landlord = landlordOf("Context Recheck");
		Landlord second = ofRecord("Context Recheck Second", landlord.record(), landlord.phone());
		String newPhone = recordPhone();
		leadPhone(landlord.leadId(), newPhone);
		leadPhone(second.leadId(), landlord.phone());
		contactChanged(admin, landlord.leadId(), null, newPhone);
		String later = selectedHouse("Context Recheck Later").leadId();
		paperOwners().accepted(intakeId(later), landlord.record(), Instant.now());

		JsonNode context = checkContextOk(manager, landlord.leadId());

		assertFalse(context.path("recheckOnly").asBoolean(true));
		assertTrue(context.path("recheckDue").asBoolean());
		assertEquals(null, time(context, "earliestContactAfter"), "a check of the evidence is no recheck");
		JsonNode recheck = context.path("recheck");
		assertEquals(Set.of("mayRecheck", "earliestContactAfter", "newPhoneSameAsLeadPhone", "leadPhoneUsable", "leadPhoneReason",
				"evidences"), new TreeSet<>(AcquisitionApiTestSupport.fieldNames(recheck)));
		assertTrue(recheck.path("mayRecheck").asBoolean());
		assertEquals(lastAt(landlord.record(), "CONTACT_CHANGED"), time(recheck, "earliestContactAfter"));
		assertTrue(recheck.path("newPhoneSameAsLeadPhone").asBoolean());
		assertFalse(context.path("sameAsLeadPhone").asBoolean(true));
		assertLeadPhone(true, null, recheck);
		assertTrue(recheck.path("evidences").isNull(), "the name did not change");

		JsonNode ofSecond = checkContextOk(manager, second.leadId());
		assertFalse(ofSecond.path("recheck").path("newPhoneSameAsLeadPhone").asBoolean(true));
		assertTrue(ofSecond.path("sameAsLeadPhone").asBoolean());
		assertLeadPhone(true, null, ofSecond.path("recheck"));
		JsonNode ofLater = checkContextOk(manager, later);
		assertLeadPhone(false, "NO_EARLIER_EVIDENCE", ofLater.path("recheck"));
		assertTrue(ofLater.path("leadPhoneUsable").asBoolean(), "for a check of the evidence it may serve");
		paperOwners().leadPhoneDropped(landlord.record(), second.leadId(), admin.userId());
		assertLeadPhone(false, "DROPPED", checkContextOk(manager, second.leadId()).path("recheck"));

		assertFalse(checkContextOk(admin, landlord.leadId()).path("recheck").path("mayRecheck").asBoolean(true), "who changed it");
	}

	/** A new name is compared with every paper that was accepted, not with those of the lead alone (BR-29). */
	@Test
	void context_recheck_nameChanged_everyPaper() throws Exception {
		Landlord landlord = landlordOf("Context Papers");
		Landlord second = ofRecord("Context Papers Second", landlord.record(), landlord.phone());
		jdbc.update("update inventory_owner_proofs set document_type = 'SALE_CONTRACT', document_date = '2021-03-09',"
				+ " owner_check_at = owner_check_at + interval '1 second' where id = ?", second.proofId());
		Landlord cancelled = ofRecord("Context Papers Cancelled", landlord.record(), landlord.phone());
		paperOwners().cancel(cancelled.proofId(), Instant.now());
		paperOwners().waiting(intakeId(selectedHouse("Context Papers Waiting").leadId()), landlord.record());
		contactChanged(admin, landlord.leadId(), "Nguyễn Thị Giấy Tờ", null);

		JsonNode recheck = checkContextOk(manager, landlord.leadId()).path("recheck");

		assertTrue(recheck.path("newPhoneSameAsLeadPhone").isNull(), "no phone waits");
		JsonNode papers = recheck.path("evidences");
		assertEquals(2, papers.path("total").asInt(), papers.toString());
		assertPaper("SALE_CONTRACT", "2021-03-09", second.proofId(), papers.path("newest").path(0));
		assertPaper("TITLE_CERTIFICATE", "2020-05-04", landlord.proofId(), papers.path("newest").path(1));
		assertEquals(2, papers.path("newest").size());

		copies(251, "inventory_owner_proofs", "id = ?", "'id', 'MANYPAPER' || n, 'voided_at', original.owner_check_at", landlord.proofId());
		try {
			JsonNode many = checkContextOk(manager, landlord.leadId()).path("recheck").path("evidences");
			assertEquals(253, many.path("total").asInt());
			assertEquals(250, many.path("newest").size());
		} finally {
			jdbc.update("delete from inventory_owner_proofs where id like 'MANYPAPER%'");
		}
	}

	private void assertPaper(String type, String date, String proofId, JsonNode paper) {
		assertEquals(Set.of("documentType", "documentDate", "fileReference"), new TreeSet<>(AcquisitionApiTestSupport.fieldNames(paper)));
		assertEquals(type, paper.path("documentType").asString());
		assertEquals(date, paper.path("documentDate").asString());
		assertEquals(proofRow(proofId).get("file_reference"), paper.path("fileReference").asString());
	}

	@Test
	void context_releasesWithBasis() throws Exception {
		Landlord landlord = landlordOf("Context Releases");
		Landlord second = ofRecord("Context Releases Second", landlord.record(), landlord.phone());
		leadPhone(landlord.leadId(), landlord.phone());
		JsonNode before = checkContextOk(manager, landlord.leadId());
		assertNotes(before.path("phoneReleases"), 0, null, null, false);
		assertNotes(before.path("phoneRestorations"), 0, null, null, false);
		phoneReleased(admin, landlord.leadId());
		SurveyApiTestSupport.ok(restoreLeadPhone(manager, landlord.leadId(), leadPhoneRestoration(landlord.proofId())));
		Instant released = lastAt(landlord.record(), "PHONE_RELEASED");
		Instant restored = lastAt(landlord.record(), "LEAD_PHONE_RESTORED");

		for (Landlord each : List.of(landlord, second)) {
			JsonNode context = checkContextOk(manager, each.leadId());
			boolean ofThisLead = each == landlord;
			assertNotes(context.path("phoneReleases"), 1, released, "The number belongs to somebody else now", ofThisLead);
			assertNotes(context.path("phoneRestorations"), 1, restored, "The owner of the lead answered on it", ofThisLead);
		}

		copies(60, "landlord_party_history", "party_id = ? and type = 'PHONE_RELEASED'",
				"'id', original.id + n, 'occurred_at', original.occurred_at - n * interval '1 minute'", landlord.record());
		JsonNode many = checkContextOk(manager, landlord.leadId()).path("phoneReleases");
		assertEquals(61, many.path("total").asInt());
		assertEquals(50, many.path("newest").size());
		assertEquals(released, time(many.path("newest").path(0), "recordedAt"));
	}

	private static void assertNotes(JsonNode notes, int total, Instant at, String basis, boolean ofThisLead) {
		assertEquals(total, notes.path("total").asInt(-1), notes.toString());
		assertEquals(total, notes.path("newest").size());
		if (total > 0) {
			JsonNode newest = notes.path("newest").path(0);
			assertEquals(Set.of("recordedAt", "basis", "ofThisLead"), new TreeSet<>(AcquisitionApiTestSupport.fieldNames(newest)));
			assertEquals(at, time(newest, "recordedAt"));
			assertEquals(basis, newest.path("basis").asString());
			assertEquals(ofThisLead, newest.path("ofThisLead").asBoolean(!ofThisLead));
		}
	}

	@Test
	void context_correction_saysSo() throws Exception {
		Landlord landlord = landlordOf("Context Correction");
		assertFalse(checkContextOk(manager, landlord.leadId()).path("correction").asBoolean(true));

		String correction = corrected(admin, landlord.leadId());

		JsonNode context = checkContextOk(manager, landlord.leadId());
		assertEquals(correction, context.path("proofId").asString());
		assertTrue(context.path("correction").asBoolean());
		Result original = contextOf(manager, landlord.leadId(), landlord.proofId());
		SurveyApiTestSupport.ok(original);
		assertFalse(original.body().path("correction").asBoolean(true));
	}

	@Test
	void context_pendingPhoneBecameStaff_noRefusalRow() throws Exception {
		Landlord landlord = landlordOf("Context Pending Staff");
		String newPhone = recordPhone();
		assertFalse(checkContextOk(manager, landlord.leadId()).path("pendingPhoneNotAccepted").asBoolean(true), "nothing waits");
		contactChanged(admin, landlord.leadId(), null, newPhone);
		assertFalse(checkContextOk(manager, landlord.leadId()).path("pendingPhoneNotAccepted").asBoolean(true));

		becomesStaffPhone(newPhone);

		JsonNode context = checkContextOk(manager, landlord.leadId());
		assertTrue(context.path("pendingPhoneNotAccepted").asBoolean());
		assertFalse(context.path("storedPhoneNotAccepted").asBoolean(true));
		assertEquals(0, accessRows(landlord.leadId(), "LANDLORD_PHONE_REFUSED"));
	}

	@Test
	void context_noMark_recheckNull() throws Exception {
		Landlord landlord = landlordOf("Context No Mark");
		String waits = waiting("Context No Mark Waiting", recordPhone());

		for (String lead : List.of(landlord.leadId(), waits)) {
			JsonNode context = checkContextOk(manager, lead);
			assertTrue(context.has("recheck") && context.path("recheck").isNull(), context.toString());
			assertFalse(context.path("recheckOnly").asBoolean(true));
		}
	}

	/** A manager who corrected this evidence, so that they check it no more, but may still check the landlord's contact. */
	private TestUser corrector(String fullName, Landlord landlord) throws Exception {
		TestUser corrector = staff(fullName, "SALES_MANAGER");
		corrected(corrector, landlord.leadId());
		return corrector;
	}

	/** Whoever may only check the contact reads what that needs, and no sign of what the evidence went through (PL-45). */
	@Test
	void context_recheckOnly_whatItHolds() throws Exception {
		Passed passed = house(unique("Context Recheck Only"));
		String lead = passed.leadId();
		Instant saidNo = withdrawnByAccount(passed);
		String phone = recordPhone();
		for (String reason : List.of("DOCUMENT_MISSING", "OUT_OF_SCOPE")) {
			recorded(lead, NAME, phone);
			paperRefused(manager, lead, reason);
		}
		String record = paperOwners().record(phone);
		Landlord landlord = new Landlord(lead, record, paperOwners().accepted(intakeId(lead), record, Instant.now()), phone);
		// The fixture checks a minute after the call, which would be later than the acceptance below
		jdbc.update("update inventory_owner_proofs set owner_check_at = confirmed_at where id = ?", landlord.proofId());
		TestUser corrector = corrector("Context Corrector", landlord);
		acceptedRightNow(manager, lead);
		phoneReleased(admin, lead);
		String between = recordPhone();
		contactChanged(admin, lead, null, between);
		contactRechecked(manager, lead, "NEW_CONTACT");
		contactChanged(admin, lead, "Nguyễn Thị Kiểm Lại", recordPhone());
		int before = accessRows(lead, READ);

		Result answer = checkContext(corrector, lead);

		SurveyApiTestSupport.ok(answer);
		JsonNode context = answer.body();
		assertEquals(Set.of("proofId", "version", "landlordVersion", "questionVersion", "accepted", "onCurrentIntake", "recheckDue",
				"documentType", "documentDate", "fileReference", "storedName", "storedPhone", "pendingName", "pendingPhone",
				"sameAsLeadPhone", "storedPhoneNotAccepted", "pendingPhoneNotAccepted", "otherEvidence", "recheckOnly", "recheck",
				"phoneReleases", "phoneRestorations"), notNull(context));
		for (String field : OF_THE_CHECK) {
			assertTrue(context.has(field) && context.path(field).isNull(), field);
		}
		assertTrue(context.path("recheckOnly").asBoolean());
		assertTrue(context.path("accepted").asBoolean());
		assertEquals(proofInForce(lead), context.path("proofId").asString());
		assertEquals("SALE_CONTRACT", context.path("documentType").asString());
		assertEquals(between, context.path("storedPhone").asString());
		assertEquals("Nguyễn Thị Kiểm Lại", context.path("pendingName").asString());
		assertTrue(context.path("recheck").path("mayRecheck").asBoolean());
		assertEquals(lastAt(record, "CONTACT_CHANGED"), time(context.path("recheck"), "earliestContactAfter"));
		assertEquals(2, context.path("recheck").path("evidences").path("total").asInt());
		assertEquals(1, context.path("phoneReleases").path("total").asInt());
		assertEquals("The number belongs to somebody else now",
				context.path("phoneReleases").path("newest").path(0).path("basis").asString());
		for (String gone : List.of("The checker noted this", "DOCUMENT_MISSING", "OUT_OF_SCOPE",
				saidNo.truncatedTo(ChronoUnit.MILLIS).toString().replace("Z", ""))) {
			assertFalse(answer.rawBody().contains(gone), gone);
		}
		assertEquals(before + 1, accessRows(lead, READ));
		assertEquals(0, accessRows(lead, DENIED));

		SurveyApiTestSupport.ok(checkContact(corrector, lead, contactCheck(context.path("proofId").asString(), "NEW_CONTACT")));
	}

	/** Their correction was refused and newer evidence waits: without an id they read about the latest acceptance. */
	@Test
	void context_recheckOnly_latestAcceptance() throws Exception {
		Landlord landlord = landlordOf("Context Recheck Older");
		String lead = landlord.leadId();
		TestUser corrector = corrector("Context Refused Corrector", landlord);
		paperRefused(manager, lead, "DOCUMENT_MISSING");
		recorded(lead, NAME, landlord.phone());
		String waits = proofInForce(lead);
		SurveyApiTestSupport.ok(changeContact(admin, lead,
				with(contact(landlord.proofId(), "Nguyễn Thị Kiểm Lại", null), "deadEndConfirmed", true)));

		JsonNode context = checkContextOk(corrector, lead);

		assertTrue(context.path("recheckOnly").asBoolean());
		assertEquals(landlord.proofId(), context.path("proofId").asString());
		JsonNode other = context.path("otherEvidence").path(0);
		assertEquals(waits, other.path("proofId").asString());
		assertTrue(other.path("sameRecord").asBoolean());
		assertEquals(waits, checkContextOk(manager, lead).path("proofId").asString());
	}

	@Test
	void context_recheckOnly_closedOtherwise() throws Exception {
		Landlord landlord = landlordOf("Context Closed");
		String lead = landlord.leadId();
		TestUser corrector = corrector("Context Closed Corrector", landlord);
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", contextOf(corrector, lead, landlord.proofId()));
		paperRefused(manager, lead, "DOCUMENT_MISSING");
		recorded(lead, NAME, landlord.phone());
		String waits = proofInForce(lead);
		// By now they could check the contact, but there is nothing to check
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", contextOf(corrector, lead, landlord.proofId()));
		SurveyApiTestSupport.ok(changeContact(admin, lead,
				with(contact(landlord.proofId(), "Nguyễn Thị Đóng", null), "deadEndConfirmed", true)));
		SurveyApiTestSupport.ok(contextOf(corrector, lead, landlord.proofId()));

		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", contextOf(corrector, lead, waits));
		assertEquals(403, checkContext(leader, lead).status());
		TestUser assignee = staff("Context Closed Assignee", "SALES_MANAGER");
		jdbc.update("update owner_leads set assigned_user_id = ? where id = ?", assignee.userId(), lead);
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", checkContext(assignee, lead));
		jdbc.update("update owner_leads set assigned_user_id = ? where id = ?", sale.userId(), lead);

		Object version = party(landlord.record()).get("version");
		long intake = versionOf(leader, lead);
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", accept(corrector, lead, meeting(landlord.proofId(), (Long) version, intake)));
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", refusePaper(corrector, lead, refusal(landlord.proofId(), "OTHER", intake)));
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED",
				cancelPaper(corrector, lead, cancellation(landlord.proofId(), (Long) version, intake)));
		SurveyApiTestSupport.ok(contextOf(corrector, lead, landlord.proofId()));

		SurveyApiTestSupport.ok(changeContact(corrector, lead,
				with(contact(landlord.proofId(), null, recordPhone()), "deadEndConfirmed", true)));
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", contextOf(corrector, lead, landlord.proofId()));
	}

	/** The fields that became nullable are null for nobody who checks the evidence. */
	@Test
	void context_checkerOfTheEvidence_getsEverything() throws Exception {
		Landlord landlord = landlordOf("Context Everything");
		contactChanged(admin, landlord.leadId(), "Nguyễn Thị Đầy Đủ", null);

		JsonNode context = checkContextOk(manager, landlord.leadId());

		assertFalse(context.path("recheckOnly").asBoolean(true));
		Set<String> always = new TreeSet<>(OF_THE_CHECK);
		always.removeAll(Set.of("earliestContactAfter", "latestStopOnAnyHome", "accountWithdrawnAt", "typedName", "typedPhone",
				"leadPhoneReason"));
		assertEquals(Set.of(), missing(always, notNull(context)));
		String waits = waiting("Context Everything Waiting", recordPhone());
		always.addAll(Set.of("typedName", "typedPhone"));
		assertEquals(Set.of(), missing(always, notNull(checkContextOk(manager, waits))));
	}

	private static Set<String> missing(Set<String> expected, Set<String> found) {
		Set<String> missing = new TreeSet<>(expected);
		missing.removeAll(found);
		return missing;
	}
}
