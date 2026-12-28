package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.usecase.intake.InventoryIntakeReadinessUseCase;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeUseCase;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * A manager corrects what was typed from the paper of a landlord whose evidence was accepted (property-create paper-owner spec
 * 4.4; property-create BR-29): the home stops, the landlord stays who they are, and somebody else checks again. Needs Docker.
 */
class LandlordCorrectionApiPostgresTest extends CaseAnswerApiTestBase {

	private static final String NAME = "Nguyễn Thị Đính Chính";

	@Autowired
	private InventoryIntakeReadinessUseCase readiness;

	@Autowired
	private UnitIntakeUseCase unitIntakes;

	@Override
	String phonePrefix() {
		return "0796";
	}

	/** An open intake with accepted evidence of a landlord who is new. */
	private String acceptedLead(String text) throws Exception {
		Passed passed = house(unique(text));
		acceptedEvidence(passed, NAME, recordPhone());
		return passed.leadId();
	}

	/** The result of a create on evidence of a landlord who is new. */
	private String completedLead(String text) throws Exception {
		Passed passed = house(unique(text));
		completedOnPaper(passed, NAME, recordPhone());
		return passed.leadId();
	}

	private Result assertNotCorrected(int status, String code, String leadId, Map<String, Object> body) throws Exception {
		return assertNothingStored(status, code, leadId, () -> correct(manager, leadId, body));
	}

	private static Instant instant(Object stored) {
		return time(stored);
	}

	// ==================== what it stops ====================

	/** One home with the results of two leads, and a third lead with another home of the same landlord. */
	private record Homes(TwoLeads shared, String elsewhere) {

		String first() {
			return shared.first().leadId();
		}

		String second() {
			return shared.second().leadId();
		}
	}

	private Homes homes(String text) throws Exception {
		TwoLeads shared = twoLeadsOneHome(text, Instant.now().minusSeconds(3600));
		Homes homes = new Homes(shared, homeOf(shared.party(), text + " Elsewhere").leadId());
		assertEquals(List.of(true, true, true), usable(homes));
		return homes;
	}

	private List<Boolean> usable(Homes homes) throws Exception {
		return List.of(usable(homes.first()), usable(homes.second()), usable(homes.elsewhere()));
	}

	@Test
	void correct_stopsOneProperty() throws Exception {
		Homes homes = homes("Correct One Home");

		corrected(admin, homes.first());

		assertEquals(List.of(false, false, true), usable(homes));
		assertEquals(Set.of("OWNER_NOT_CONFIRMED"), readinessReasons(blockOk(leader, homes.first())));
		JsonNode other = blockOk(leader, homes.second()).path("readiness");
		assertEquals("[\"PROPERTY_STOP\"]", other.path("units").path(0).path("reasons").toString(), other.toString());
		for (String lead : List.of(homes.first(), homes.second(), homes.elsewhere())) {
			assertEquals(List.of(), withdrawalsOf(lead));
			assertEquals(List.of(), suspensionsInHistory(lead), "a correction is no word of the landlord");
		}
	}

	@Test
	void correct_stopsOneProperty_forUnitsMatches() throws Exception {
		Homes homes = homes("Correct One Home Set");
		UnitIntakeParity parity = new UnitIntakeParity(unitIntakes, readiness, jdbc);

		corrected(admin, homes.first());

		parity.check(homes.first(), homes.second());
		parity.check(homes.elsewhere());
	}

	/** What was built on the evidence goes; the record, its version and the trail of who worked the lead stay as they were. */
	@Test
	void correct_openRow_backToWaiting() throws Exception {
		Passed passed = house(unique("Correct Open Row"));
		String phone = recordPhone();
		acceptedEvidence(passed, NAME, phone);
		readyToComplete(passed);
		String lead = passed.leadId();
		String before = proofInForce(lead);
		Map<String, Object> record = party(partyOf(lead));
		String caseId = openCase(lead, home("Correct Open Row Home"));
		int events = count("select count(*) from inventory_intake_events where intake_id = ?", intakeId(lead));

		Result answer = correct(manager, lead, correction(lead));

		SurveyApiTestSupport.ok(answer);
		assertEquals("AWAITING_OWNER", answer.body().path("status").asString());
		assertEquals("CHECK_REQUIRED", answer.body().path("paperOwner").path("state").asString());
		assertEquals("SALE_CONTRACT", answer.body().path("paperOwner").path("documentType").asString());
		Map<String, Object> row = intakeRow(lead);
		assertEquals("AWAITING_OWNER", row.get("status"));
		assertNull(row.get("target_mode"));
		assertNull(row.get("preview_hash"));
		assertTrue(row.get("availability") == null || "[]".equals(row.get("availability")), "" + row.get("availability"));
		assertEquals("CLOSED", caseRow(caseId).get("status"));

		Map<String, Object> old = proofRow(before);
		assertEquals("DONE", old.get("owner_check"));
		assertEquals(old.get("corrected_at"), old.get("voided_at"));
		assertNull(old.get("withdrawn_at"));
		Map<String, Object> now = evidenceInForce(lead);
		assertNotEquals(before, now.get("id"));
		assertEquals("REQUIRED", now.get("owner_check"));
		assertEquals("Nguyễn Thị Sửa", now.get("name_on_document"));
		assertEquals(phone, now.get("typed_phone"), "the number of the record, for whoever reads it");
		assertEquals("SALE_CONTRACT", now.get("document_type"));
		assertEquals(Date.valueOf(LocalDate.of(2021, 3, 9)), now.get("document_date"));
		assertEquals("HS-2026-00034", now.get("file_reference"));
		assertEquals(manager.userId(), now.get("recorded_by_user_id"));
		assertEquals(old.get("corrected_at"), now.get("recorded_at"));
		assertEquals(record.get("id"), now.get("party_id"));
		assertEquals(record.get("stops"), now.get("party_stops"));

		assertEquals(record, party(record.get("id")));
		Map<String, Object> entry = lastHistory(record.get("id"));
		assertEquals("EVIDENCE_CORRECTED", entry.get("type"));
		assertEquals(now.get("id"), entry.get("proof_id"));
		assertEquals(manager.userId(), entry.get("actor_user_id"));
		assertEquals(lead, entry.get("lead_id"));
		assertEquals(now.get("recorded_at"), entry.get("occurred_at"));
		assertEquals(events, count("select count(*) from inventory_intake_events where intake_id = ?", intakeId(lead)));
	}

	/** A manager's answer named the record of this evidence, and the correction keeps the record. */
	@Test
	void correct_boundRecord_stays() throws Exception {
		Asked asked = asked("Correct Bound");
		ruledSame(asked.caseId(), SAME);
		recorded(asked.leadId(), NAME, recordPhone());
		accepted(admin, asked.leadId());
		assertEquals(asked.home().record(), partyOf(asked.leadId()));

		corrected(manager, asked.leadId());

		assertEquals(asked.home().record(), partyOf(asked.leadId()));
		assertTrue(checkContextOk(admin, asked.leadId()).path("boundByAnswer").asBoolean());
		acceptedRightNow(admin, asked.leadId());
		assertForcedTo(asked.leadId(), asked.home().propertyId());
	}

	/** Until it is restored the result names older evidence: that one is corrected too, each time, and named as before. */
	@Test
	void correct_resultNamesOlderProof_bothStamped() throws Exception {
		String lead = completedLead("Correct Both");
		String named = (String) intakeRow(lead).get("proof_id");
		homeWithdrawn(sale, lead);
		Object withdrawnAt = proofRow(named).get("withdrawn_at");
		recorded(lead, NAME, (String) party(partyOfNamed(named)).get("phone"));
		acceptedRightNow(manager, lead);
		String second = proofInForce(lead);

		corrected(admin, lead);

		Object first = proofRow(second).get("corrected_at");
		assertEquals(first, proofRow(named).get("corrected_at"));
		assertEquals(withdrawnAt, proofRow(named).get("withdrawn_at"));
		assertEquals("COMPLETED", intakeRow(lead).get("status"));
		assertEquals(named, intakeRow(lead).get("proof_id"));

		acceptedRightNow(manager, lead);
		String third = proofInForce(lead);
		corrected(admin, lead);

		Instant again = instant(proofRow(third).get("corrected_at"));
		assertTrue(again.isAfter(instant(first)));
		assertEquals(again, instant(proofRow(named).get("corrected_at")));
		assertEquals(first, proofRow(second).get("corrected_at"), "neither in force nor named");
		assertRefused(409, "OWNER_PROOF_REQUIRED", sendRestoration(lead));
	}

	private Object partyOfNamed(String proofId) {
		return proofRow(proofId).get("party_id");
	}

	@Test
	void correct_ownershipUnverified_restorationVerifies() throws Exception {
		String lead = completedLead("Correct Ownership");
		String party = partyOf(lead);
		String home = (String) intakeRow(lead).get("result_property_id");
		String elsewhere = homeOf(party, "Correct Ownership Elsewhere").propertyId();
		assertEquals(Map.of(home, "VERIFIED", elsewhere, "VERIFIED"), ownersOf(party));

		corrected(admin, lead);
		assertEquals(Map.of(home, "UNVERIFIED", elsewhere, "VERIFIED"), ownersOf(party));

		acceptedRightNow(manager, lead);
		assertEquals(Map.of(home, "UNVERIFIED", elsewhere, "VERIFIED"), ownersOf(party), "the assignee restores");
		assertFalse(usable(lead));

		SurveyApiTestSupport.ok(sendRestoration(lead));
		assertEquals(Map.of(home, "VERIFIED", elsewhere, "VERIFIED"), ownersOf(party));
		assertTrue(usable(lead));
	}

	/** The verification of the OWNER row of each home of this record. */
	private Map<String, String> ownersOf(String party) {
		Map<String, String> states = new TreeMap<>();
		jdbc.queryForList("select property_id, verification_state from property_ownerships where party_id = ? and relation_type ="
				+ " 'OWNER'", party).forEach(row -> states.put((String) row.get("property_id"), (String) row.get("verification_state")));
		return states;
	}

	/** A pending contact is no reason to leave wrong evidence in force. */
	@Test
	void correct_duringRecheck_ok() throws Exception {
		String lead = acceptedLead("Correct Recheck");
		paperOwners().recheck(partyOf(lead), Instant.now());

		corrected(manager, lead);

		assertRefused(409, "LANDLORD_RECHECK_PENDING", accept(admin, lead, meeting(checkContextOk(admin, lead))));
	}

	/** With the paper path off nobody records, and what a manager does about a landlord goes on (paper-owner spec 4.8). */
	@Test
	void correct_switchOff_ok() throws Exception {
		String lead = completedLead("Correct Switch Off");
		ports.paperPath(false);

		corrected(admin, lead);

		assertRefused(409, "OWNER_PATH_CLOSED", record(lead, NAME, recordPhone()));
		acceptedRightNow(manager, lead);
		SurveyApiTestSupport.ok(sendRestoration(lead));
		assertTrue(usable(lead));
	}

	// ==================== what it refuses ====================

	/** Without a phone nobody could check the new evidence. */
	@Test
	void correct_afterRelease_409() throws Exception {
		String lead = acceptedLead("Correct Released");
		String party = partyOf(lead);
		paperOwners().recheck(party, Instant.now());
		paperOwners().phone(party, null);

		assertNotCorrected(409, "LANDLORD_RECHECK_PENDING", lead, correction(lead));
	}

	/** Evidence that a stop, a withdrawal or a cancellation ended is recorded again by the assignee. */
	@Test
	void correct_notLive_409() throws Exception {
		String withdrawn = acceptedLead("Correct Withdrawn");
		Map<String, Object> body = correction(withdrawn);
		homeWithdrawn(sale, withdrawn);
		assertNotCorrected(409, "INTAKE_STATE", withdrawn, with(body, "expectedVersion", versionOf(sale, withdrawn)));

		String stopped = acceptedLead("Correct Stopped");
		everyHomeStopped(leader, stopped, proofInForce(stopped));
		assertNotCorrected(409, "INTAKE_STATE", stopped, correction(stopped));

		String cancelled = acceptedLead("Correct Cancelled");
		String proof = proofInForce(cancelled);
		Object party = partyOf(cancelled);
		paperCancelled(manager, cancelled);
		assertNotCorrected(409, "INTAKE_STATE", cancelled, correction(proof, (Long) party(party).get("version"),
				versionOf(sale, cancelled)));
	}

	@Test
	void correct_waitingEvidence_409() throws Exception {
		String lead = selectedHouse("Correct Waiting").leadId();
		recorded(lead, NAME, recordPhone());

		assertNotCorrected(409, "INTAKE_STATE", lead, correction(lead));
	}

	/** Whoever names evidence of another lead, or an account's confirmation, learns nothing about it. */
	@Test
	void correct_foreignProof_404() throws Exception {
		Passed passed = house(unique("Correct Foreign"));
		withdrawnByAccount(passed);
		String lead = passed.leadId();
		recorded(lead, NAME, recordPhone());
		acceptedRightNow(manager, lead);
		String ofAccount = jdbc.queryForObject("select id from inventory_owner_proofs where lead_id = ? and user_id is not null",
				String.class, lead);
		String ofOther = proofInForce(acceptedLead("Correct Foreign Other"));

		for (String proof : List.of(ofOther, ofAccount, UNKNOWN_ID)) {
			assertNotCorrected(404, "NOT_FOUND", lead, with(correction(lead), "proofId", proof));
		}
	}

	@Test
	void correct_gateClosed_409() throws Exception {
		for (String lead : List.of(acceptedLead("Correct On Hold"), completedLead("Correct Result On Hold"))) {
			hold(lead);
			assertRefused(409, "INTAKE_GATE_FAILED", correct(manager, lead, correction(lead)));
			assertNull(evidenceInForce(lead).get("corrected_at"));
		}
	}

	@Test
	void correct_staleVersions_409() throws Exception {
		String lead = completedLead("Correct Stale");
		String named = proofInForce(lead);
		homeWithdrawn(sale, lead);
		recorded(lead, NAME, (String) party(partyOfNamed(named)).get("phone"));
		acceptedRightNow(manager, lead);
		Map<String, Object> body = correction(lead);

		assertNotCorrected(409, "CONCURRENT_MODIFICATION", lead, with(body, "proofId", named));
		for (String version : List.of("expectedVersion", "landlordVersion")) {
			assertNotCorrected(409, "CONCURRENT_MODIFICATION", lead, with(body, version, (Long) body.get(version) - 1));
		}
		SurveyApiTestSupport.ok(correct(manager, lead, body));
	}

	// ==================== the check that follows ====================

	/** Nobody accepts what they typed themselves; whoever accepted the evidence before may be the one who corrects it. */
	@Test
	void accept_ownCorrection_403() throws Exception {
		String lead = acceptedLead("Correct Own");
		String proof = corrected(manager, lead);
		Map<String, Object> body = meeting(checkContextOk(admin, lead));

		assertNothingStored(403, "OWNER_CHECK_NOT_ALLOWED", lead, () -> accept(manager, lead, body));

		assertEquals(403, checkContext(manager, lead).status());
		acceptedRightNow(admin, lead);
		assertEquals("DONE", proofRow(proof).get("owner_check"));
	}

	/** On a lead without a home nothing else would say that the call has to be a new one. */
	@Test
	void accept_correction_callBeforeIt_refused() throws Exception {
		String lead = acceptedLead("Correct Early Call");
		Instant before = Instant.now();
		String proof = corrected(manager, lead);
		Instant correctedAt = instant(proofRow(proof).get("recorded_at"));

		JsonNode context = checkContextOk(admin, lead);
		assertEquals(correctedAt, Instant.parse(context.path("earliestContactAfter").asString()));
		for (Instant early : List.of(before, correctedAt)) {
			assertNothingStored(400, "PAPER_CHECK_INCOMPLETE", lead,
					() -> accept(admin, lead, with(meeting(context), "contactedAt", early.toString())), "contactedAt");
		}

		acceptedRightNow(admin, lead);
	}

	/** Nobody typed the phone of a correction, so it is no reason to refuse once the record has another one. */
	@Test
	void accept_correction_phoneNotCompared() throws Exception {
		String lead = acceptedLead("Correct Phone");
		corrected(manager, lead);
		paperOwners().phone(partyOf(lead), recordPhone());

		acceptedRightNow(admin, lead);

		assertPaperState("CHECKED", lead);
	}

	/**
	 * A manager who corrects does not become somebody who works the lead (PL-18); a leader who recorded the evidence before that
	 * still reads what they read then.
	 */
	@Test
	void landlord_afterCorrection_managerStillManages() throws Exception {
		TestUser recorder = staff("Correct Recorder", "SALE_LEADER", "SALES_MANAGER");
		String lead = acceptedLead("Correct Reads");
		String accepted = proofInForce(lead);
		recordedBy(accepted, recorder);

		corrected(manager, lead);

		for (TestUser caller : List.of(manager, admin, leader)) {
			JsonNode read = landlordOk(caller, lead);
			assertEquals("CHECK_REQUIRED", read.path("state").asString());
			assertEquals(accepted, read.path("managed").path("proofId").asString(), read.toString());
		}
		for (TestUser caller : List.of(recorder, sale)) {
			JsonNode read = landlordOk(caller, lead);
			assertTrue(read.path("managed").isNull(), read.toString());
			assertEquals("Nguyễn Thị Sửa", read.path("fullName").asString());
		}
	}

	/** The acceptance was a mistake as well: it is cancelled as any that is over, and the corrected evidence goes on waiting. */
	@Test
	void cancel_afterCorrection_ok() throws Exception {
		String lead = acceptedLead("Correct Cancel");
		String accepted = proofInForce(lead);
		String waiting = corrected(manager, lead);
		Object correctedAt = proofRow(accepted).get("corrected_at");
		Map<String, Object> row = intakeRow(lead);
		Object party = partyOf(lead);

		SurveyApiTestSupport.ok(cancelPaper(admin, lead, cancellation(accepted, (Long) party(party).get("version"),
				versionOf(admin, lead))));

		assertEquals(admin.userId(), proofRow(accepted).get("cancelled_by_user_id"));
		assertEquals(correctedAt, proofRow(accepted).get("corrected_at"));
		assertEquals(row, intakeRow(lead));
		assertEquals(waiting, proofInForce(lead));
		assertNull(party(party).get("discarded_at"));
		assertNull(party(party).get("checked_at"));
		acceptedRightNow(admin, lead);
		assertPaperState("CHECKED", lead);
	}
}
