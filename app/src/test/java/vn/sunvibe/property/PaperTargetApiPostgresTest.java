package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.property.core.application.usecase.intake.InventoryIntakeReadinessUseCase;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeUseCase;
import vn.sunvibe.property.core.domain.policy.intake.AddressNormalizer;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * Search, target, availability and preview on accepted evidence on paper (property-create paper-owner spec 4.4, 4.10, 4.11),
 * with the switch on. Needs Docker.
 */
class PaperTargetApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Đích";
	private static final String CLOSED = "OWNER_PROOF_REQUIRED";

	@Autowired
	private InventoryIntakeReadinessUseCase readiness;

	@Autowired
	private UnitIntakeUseCase unitIntakes;

	@Override
	String phonePrefix() {
		return "0890";
	}

	/** A house whose evidence of this landlord a manager accepted. */
	private Passed acceptedHouse(String text, String phone) throws Exception {
		Passed passed = house(unique(text));
		acceptedEvidence(passed, NAME, phone);
		return passed;
	}

	private Passed acceptedHouse(String text) throws Exception {
		return acceptedHouse(text, recordPhone());
	}

	/** A home of this record, completed on another lead a day ago. */
	private String homeOf(String recordId, String text) throws Exception {
		Passed passed = house(unique(text));
		onAccountPath(() -> createdHouse(passed, owner()));
		paperOwners().paperResult(passed.leadId(), recordId, Instant.now().minusSeconds(86_400));
		return (String) intakeRow(passed.leadId()).get("result_property_id");
	}

	private String codeOf(String propertyId) {
		return jdbc.queryForObject("select property_code from properties where id = ?", String.class, propertyId);
	}

	private Result link(Passed passed, String propertyId, String unitId) throws Exception {
		return linkTarget(passed.leadId(), propertyId, passed.spaceIds(), List.of(unitId));
	}

	// ==================== the gate (spec 4.4) ====================

	@Test
	void gate_paper_eachReason() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed waiting = selectedHouse("Gate Waiting");
		recorded(waiting.leadId(), NAME, recordPhone());
		assertStepsRefused(CLOSED, waiting);
		paperRefused(manager, waiting.leadId(), "OTHER");
		assertStepsRefused(CLOSED, waiting);

		Passed cancelled = acceptedHouse("Gate Cancelled");
		paperCancelled(manager, cancelled.leadId());
		assertStepsRefused(CLOSED, cancelled);

		Passed ended = acceptedHouse("Gate Voided");
		voided(proofInForce(ended.leadId()));
		assertStepsRefused(CLOSED, ended);

		Passed stopped = acceptedHouse("Gate Stopped");
		String stoppedRecord = partyOf(stopped.leadId());
		paper.stopAll(stoppedRecord);
		assertStepsRefused(CLOSED, stopped);
		paper.active(stoppedRecord);
		assertStepsRefused(CLOSED, stopped);

		Passed recheck = acceptedHouse("Gate Recheck");
		paper.recheck(partyOf(recheck.leadId()), Instant.now());
		assertStepsRefused(CLOSED, recheck);
		paper.recheck(partyOf(recheck.leadId()), null);
		assertStepsOpen(sale, recheck);
	}

	/** A staff phone closes every step but the completion, and so does a phone nobody knows. */
	@Test
	void gate_staffPhone_closed() throws Exception {
		String phone = recordPhone();
		Passed passed = acceptedHouse("Gate Staff Phone", phone);
		ports.staffContact(LandlordTestPorts.Mode.LEAVES_OUT);
		assertStepsRefused(CLOSED, passed);
		ports.staffContact(LandlordTestPorts.Mode.REAL);
		assertStepsOpen(sale, passed);

		becomesStaffPhone(phone);

		assertStepsRefused(CLOSED, passed);
	}

	@Test
	void gate_portThrows_storesNothing() throws Exception {
		Passed passed = acceptedHouse("Gate Port Fails");
		List<Object> before = storedOf(passed.leadId());
		Long version = versionOf(sale, passed.leadId());
		ports.staffContact(LandlordTestPorts.Mode.FAILS);

		for (Map.Entry<String, StepCall> step : gatedSteps().entrySet()) {
			assertEquals(500, step.getValue().send(sale, passed, version).status(), step.getKey());
		}

		ports.staffContact(LandlordTestPorts.Mode.REAL);
		assertEquals(before, storedOf(passed.leadId()));
	}

	// ==================== who (spec 5.1) ====================

	@Test
	void paperSteps_byRole() throws Exception {
		Passed passed = acceptedHouse("Steps By Role");

		for (Map.Entry<String, StepCall> step : stepsToAResult().entrySet()) {
			Long version = versionOf(sale, passed.leadId());
			int reads = count("select count(*) from inventory_access_logs where lead_id = ?", passed.leadId());
			for (String role : List.of("TENANT", "CUSTOMER", "OWNER", "LISTING_REVIEWER")) {
				assertEquals(403, step.getValue().send(survey.user("Step " + role, role), passed, version).status(),
						step.getKey() + " " + role);
			}
			for (TestUser caller : List.of(leader, manager, admin)) {
				Result answer = step.getValue().send(caller, passed, version);
				assertRefused(403, "INTAKE_NOT_ASSIGNEE", answer);
				assertFalse(answer.rawBody().contains(NAME), step.getKey());
			}
			assertRefused(404, "NOT_FOUND", step.getValue().send(otherSale, passed, version));
			assertEquals(401, step.getValue().send(null, passed, version).status(), step.getKey());
			assertEquals(reads, count("select count(*) from inventory_access_logs where lead_id = ?", passed.leadId()), step.getKey());
			SurveyApiTestSupport.ok(step.getValue().send(sale, passed, version));
		}
	}

	@Test
	void paperSteps_afterReassignment_newAssigneeGoesOn() throws Exception {
		Passed passed = acceptedHouse("Steps Reassigned");

		fixture.checklists().reassign(leader, passed.leadId(), otherSale);

		for (Map.Entry<String, StepCall> step : stepsToAResult().entrySet()) {
			assertRefused(404, "NOT_FOUND", step.getValue().send(sale, passed, versionOf(otherSale, passed.leadId())));
		}
		assertStepsOpen(otherSale, passed);
	}

	// ==================== search and link (spec 4.10) ====================

	/** One person with an account and a record: the home of the account is no home of the record, whatever the name and phone. */
	@Test
	void search_neverShowsUserOwned() throws Exception {
		String phone = recordPhone();
		TestUser account = owner();
		jdbc.update("update users set phone_key = ?, full_name = ? where id = ?", phone, NAME, account.userId());
		Passed passed = acceptedHouse("Search Paper", phone);
		String recordHome = homeOf(partyOf(passed.leadId()), "Search Home Of The Record");
		String street = unique("Search Home Of The Account");
		String accountHome = property(account.userId(), WARD, "Hải Châu", street, "HOUSE", AddressNormalizer.normalize(street));
		ownership(accountHome, account.userId());
		String unit = unit(accountHome, "U1", "AVAILABLE");

		JsonNode ofWard = search(sale, passed.leadId(), "wardCode=" + WARD).body();

		assertEquals(1, ofWard.path("totalElements").asInt(), ofWard.toString());
		assertEquals(recordHome, ofWard.path("items").path(0).path("propertyId").asString());
		assertEquals(unitOf(recordHome), ofWard.path("items").path(0).path("units").path(0).path("unitId").asString());
		assertFalse(ofWard.toString().contains(accountHome));
		assertEquals(0, search(sale, passed.leadId(), "propertyCode=" + codeOf(accountHome)).body().path("totalElements").asInt());
		assertEquals(1, search(sale, passed.leadId(), "propertyCode=" + codeOf(recordHome)).body().path("totalElements").asInt());
		assertRefused(400, "LINK_MAPPING_INVALID", link(passed, accountHome, unit));
	}

	@Test
	void link_sameRecordOnly() throws Exception {
		Passed passed = acceptedHouse("Link Paper");
		String own = homeOf(partyOf(passed.leadId()), "Link Own Home");
		String foreign = homeOf(paperOwners().record(recordPhone()), "Link Foreign Home");

		Result unknown = link(passed, UNKNOWN_ID, unitOf(foreign));
		Result other = link(passed, foreign, unitOf(foreign));

		assertRefused(400, "LINK_MAPPING_INVALID", unknown);
		assertRefused(400, "LINK_MAPPING_INVALID", other);
		assertEquals(unknown.body().path("message"), other.body().path("message"));
		Result linked = link(passed, own, unitOf(own));
		assertEquals(200, linked.status(), linked.rawBody());
		assertEquals(codeOf(own), linked.body().path("target").path("propertyCode").asString());
	}

	// ==================== target and availability ====================

	@Test
	void target_create_ok() throws Exception {
		Passed passed = acceptedHouse("Target Create");
		String proof = proofInForce(passed.leadId());

		SurveyApiTestSupport.ok(createTarget(passed.leadId(), null));

		JsonNode block = blockOk(sale, passed.leadId());
		assertEquals("CREATE", block.path("target").path("mode").asString());
		assertEquals("OWNER_CONFIRMED", block.path("status").asString());
		assertEquals("CHECKED", block.path("paperOwner").path("state").asString());
		assertEquals(proof, proofInForce(passed.leadId()));
	}

	@Test
	void availability_ok() throws Exception {
		Passed passed = acceptedHouse("Availability Paper");
		SurveyApiTestSupport.ok(createTarget(passed.leadId(), null));

		available(passed.leadId(), passed.spaceIds(), "OCCUPIED");

		JsonNode item = blockOk(sale, passed.leadId()).path("availability").path(0);
		assertEquals(passed.spaceIds().getFirst(), item.path("spaceId").asString());
		assertEquals("OCCUPIED", item.path("state").asString());
	}

	// ==================== a decided case (spec 4.10) ====================

	/** A home of an account and evidence that names a record, ruled to be one home: held and disputed, as between two accounts. */
	@Test
	void recordCase_heldAndDisputedAsBefore() throws Exception {
		TestUser owner = owner();
		Passed first = house(unique("Record Case Home"));
		Issued issued = onAccountPath(() -> {
			Issued confirmation = checked(first, owner);
			readyToComplete(first);
			completed(first.leadId());
			return confirmation;
		});
		String home = (String) intakeRow(first.leadId()).get("result_property_id");
		Passed passed = acceptedHouse("Record Case");

		paperOwners().caseDecided(intakeId(passed.leadId()), home);

		JsonNode block = blockOk(sale, passed.leadId());
		assertEquals("CASE_OPEN", block.path("status").asString());
		assertEquals("WAITING", block.path("caseState").asString());
		assertRefused(409, "INTAKE_STATE", createTarget(passed.leadId(), null));
		assertRefused(409, "INTAKE_STATE", link(passed, home, unitOf(home)));
		assertEquals(List.of(List.of("PROPERTY_STOP")),
				readiness.readiness(first.leadId()).units().stream().map(unit -> unit.reasons()).toList());
		new UnitIntakeParity(unitIntakes, readiness, jdbc).check(first.leadId(), passed.leadId());
		onAccountPath(() -> {
			assertDisputedForTheAccount(first, issued, owner, home);
			return null;
		});
	}

	/** Neither another lead of the account nor its own restoration goes on with the home. */
	private void assertDisputedForTheAccount(Passed first, Issued issued, TestUser owner, String home) throws Exception {
		Passed another = house(unique("Record Case Other Lead"));
		checked(another, owner);
		assertRefused(409, "INTAKE_DISPUTED", link(another, home, unitOf(home)));

		assertEquals(204, withdraw(owner, issued.requestId(), passwordOf(owner)).status());
		Issued again = issued(first.leadId(), address(owner));
		confirmed(owner, again);
		assertEquals(204, enter(owner, again.requestId(), started(manager, first.leadId())).status());
		assertRefused(409, "INTAKE_DISPUTED", api.post(sale, base(first.leadId()) + "/restoration",
				Map.of("expectedVersion", versionOf(sale, first.leadId()))));
	}

	/** With one record on both sides the decision names the only home to link to. */
	@Test
	void recordCase_sameRecord_forcedToTheHome() throws Exception {
		Passed passed = acceptedHouse("Record Case Same");
		String home = homeOf(partyOf(passed.leadId()), "Record Case Same Home");

		paperOwners().caseDecided(intakeId(passed.leadId()), home);

		JsonNode block = blockOk(sale, passed.leadId());
		assertEquals("OWNER_CONFIRMED", block.path("status").asString());
		assertEquals("DECIDED", block.path("caseState").asString());
		assertEquals(codeOf(home), block.path("forcedPropertyCode").asString());
		assertRefused(409, "INTAKE_CREATE_NOT_ALLOWED", createTarget(passed.leadId(), null));
		Result linked = link(passed, home, unitOf(home));
		assertEquals(200, linked.status(), linked.rawBody());
	}

	// ==================== a new selection beside a result ====================

	/** Evidence that waits on the result ends with a new selection; a checker who read it before checks nothing any more. */
	@Test
	void newSelection_endsEvidenceWaitingOnTheResult() throws Exception {
		String phone = recordPhone();
		Passed passed = house(unique("New Selection Waiting"));
		String lead = passed.leadId();
		completedOnPaper(passed, NAME, phone);
		voided(proofInForce(lead));
		recorded(lead, NAME, phone);
		String waiting = proofInForce(lead);
		String record = partyOf(lead);
		JsonNode read = checkContextOk(manager, lead);
		Map<String, Object> result = intakeRow(lead);
		Passed again = newSurvey(passed, "New Selection Surveyed");

		selected(lead, again.spaceIds());

		Map<String, Object> ended = jdbc.queryForMap("select * from inventory_owner_proofs where id = ?", waiting);
		assertNotNull(ended.get("voided_at"));
		assertEquals("REQUIRED", ended.get("owner_check"), "nobody refused it");
		Map<String, Object> after = jdbc.queryForMap("select * from inventory_intakes where id = ?", result.get("id"));
		assertEquals("COMPLETED", after.get("status"));
		assertEquals(result.get("proof_id"), after.get("proof_id"));
		assertEquals(((Number) result.get("version")).longValue() + 1, ((Number) after.get("version")).longValue());
		assertNull(party(record).get("discarded_at"), "the result uses the record");
		assertNotAllowedAnyMore(lead, read);

		recorded(lead, NAME, phone);
		assertNotEquals(result.get("id"), intakeId(lead));
		assertEquals("REQUIRED", evidenceInForce(lead).get("owner_check"));
	}

	private void assertNotAllowedAnyMore(String lead, JsonNode read) throws Exception {
		assertNothingStored(409, "INTAKE_STATE", lead, () -> accept(manager, lead, meeting(read)));
		assertNothingStored(409, "INTAKE_STATE", lead, () -> refusePaper(manager, lead, refusal(read, "OTHER")));
		assertNothingStored(409, "INTAKE_STATE", lead, () -> cancelPaper(manager, lead, cancellation(read)));
	}

	/** What the result was completed with, and what was accepted after it, go on beside a new selection. */
	@Test
	void newSelection_acceptedEvidenceOfTheResult_stays() throws Exception {
		Passed named = house(unique("New Selection Named"));
		completedOnPaper(named, NAME, recordPhone());
		assertResultAsBefore(named);

		Passed later = house(unique("New Selection Later"));
		completedOnPaper(later, NAME, recordPhone());
		String record = partyOf(later.leadId());
		voided(proofInForce(later.leadId()));
		paperOwners().accepted(intakeId(later.leadId()), record, Instant.now().minusSeconds(60));
		assertResultAsBefore(later);
	}

	private void assertResultAsBefore(Passed passed) throws Exception {
		String lead = passed.leadId();
		Map<String, Object> result = intakeRow(lead);
		Map<String, Object> evidence = evidenceInForce(lead);
		Passed again = newSurvey(passed, "New Selection Beside");

		selected(lead, again.spaceIds());

		assertEquals(result, jdbc.queryForMap("select * from inventory_intakes where id = ?", result.get("id")));
		assertEquals(evidence, jdbc.queryForMap("select * from inventory_owner_proofs where id = ?", evidence.get("id")));
	}

	// ==================== preview (spec 4.11, 7.3) ====================

	private Passed previewable(String text, String phone) throws Exception {
		Passed passed = acceptedHouse(text, phone);
		readyToComplete(passed);
		return passed;
	}

	/** Who the landlord is and which paper names them, and nothing that reaches them. */
	@Test
	void preview_landlord_noPhone() throws Exception {
		String phone = recordPhone();
		Passed passed = previewable("Preview Landlord", phone);
		Map<String, Object> evidence = evidenceInForce(passed.leadId());

		Result answer = preview(sale, passed.leadId());

		assertEquals(200, answer.status(), answer.rawBody());
		JsonNode landlord = answer.body().path("landlord");
		assertEquals(Set.of("fullName", "documentType", "documentDate", "state"),
				Set.copyOf(AcquisitionApiTestSupport.fieldNames(landlord)));
		assertEquals(NAME, landlord.path("fullName").asString());
		assertEquals(evidence.get("document_type"), landlord.path("documentType").asString());
		assertEquals(evidence.get("document_date").toString(), landlord.path("documentDate").asString());
		assertEquals("CHECKED", landlord.path("state").asString());
		assertTrue(answer.body().has("owner") && answer.body().path("owner").isNull(), answer.rawBody());
		for (String hidden : List.of(phone, "0" + phone.substring(3), evidence.get("file_reference").toString(),
				evidence.get("party_id").toString(), evidence.get("id").toString())) {
			assertFalse(answer.rawBody().contains(hidden), "the preview holds a value it hides");
		}
	}

	@Test
	void preview_account_namesNoLandlord() throws Exception {
		Passed passed = selectedHouse("Preview Account");

		JsonNode preview = onAccountPath(() -> {
			checked(passed, owner());
			readyToComplete(passed);
			return previewOk(passed.leadId());
		});

		assertEquals("DONE", preview.path("owner").path("check").asString());
		assertTrue(preview.has("landlord") && preview.path("landlord").isNull(), preview.toString());
	}

	/** The hash stays while nothing changes, and moves when the landlord's contact was verified again. */
	@Test
	void preview_paper_stableHash() throws Exception {
		Passed passed = previewable("Preview Hash", recordPhone());

		String hash = previewOk(passed.leadId()).path("previewHash").asString();
		assertEquals(hash, previewOk(passed.leadId()).path("previewHash").asString());

		assertEquals(1, jdbc.update("update landlord_parties set checked_at = checked_at + interval '1 minute' where id = ?",
				partyOf(passed.leadId())));

		assertNotEquals(hash, previewOk(passed.leadId()).path("previewHash").asString());
	}
}
