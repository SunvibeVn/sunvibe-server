package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.usecase.intake.InventoryIntakeReadinessUseCase;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeUseCase;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;

/**
 * Restoration of a result on evidence on paper (property-create paper-owner spec 4.7, 4.11, 6.1), with the switch on. The
 * proof of a result ends, and new evidence is accepted on it, by the rows of {@link PaperOwnerFixture}. Needs Docker.
 */
class PaperRestorationApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Khôi Phục";
	private static final String CLOSED = "OWNER_PROOF_REQUIRED";

	@Autowired
	private InventoryIntakeReadinessUseCase readiness;

	@Autowired
	private UnitIntakeUseCase unitIntakes;

	@Override
	String phonePrefix() {
		return "0821";
	}

	/** A result on paper whose own proof is over. */
	private record Ended(Passed passed, String home, String proof, String party) {

		String leadId() {
			return passed.leadId();
		}
	}

	private Ended withdrawn(String text, String phone, Instant at) throws Exception {
		Passed passed = house(unique(text));
		String home = completedOnPaper(passed, NAME, phone).path("propertyId").asString();
		String proof = proofInForce(passed.leadId());
		String party = partyOf(passed.leadId());
		paperOwners().withdraw(proof, at);
		// It was recorded before the evidence that a test accepts next, which the fixture dates an hour before its call
		jdbc.update("update inventory_owner_proofs set recorded_at = recorded_at - interval '1 day' where id = ?", proof);
		return new Ended(passed, home, proof, party);
	}

	/** Withdrawn an hour ago, and new evidence accepted after a call since then. */
	private Ended provedAgain(String text, String phone) throws Exception {
		Ended ended = withdrawn(text, phone, Instant.now().minusSeconds(3600));
		paperOwners().accepted(intakeId(ended.leadId()), ended.party(), Instant.now().minusSeconds(60));
		return ended;
	}

	private Result restore(TestUser caller, String leadId, long expectedVersion) throws Exception {
		return api.post(caller, base(leadId) + "/restoration", Map.of("expectedVersion", expectedVersion));
	}

	private Result restore(String leadId) throws Exception {
		return restore(sale, leadId, versionOf(sale, leadId));
	}

	private void assertNotRestored(int status, String code, Ended ended) throws Exception {
		assertNothingStored(status, code, ended.leadId(), () -> restore(ended.leadId()));
		assertEquals(ended.proof(), intakeRow(ended.leadId()).get("proof_id"));
	}

	private void assertRestored(String leadId) throws Exception {
		Result answer = restore(leadId);
		assertEquals(200, answer.status(), answer.rawBody());
		assertEquals("[]", answer.body().path("readiness").path("reasons").toString());
		assertEquals(proofInForce(leadId), intakeRow(leadId).get("proof_id"));
	}

	private int restorationsOf(String leadId) {
		return count("select count(*) from owner_lead_activities where lead_id = ? and type = 'INVENTORY_INTAKE_RESTORED'", leadId);
	}

	@Test
	void restore_paper_ok() throws Exception {
		Ended ended = provedAgain("Restore Paper", recordPhone());
		String lead = ended.leadId();
		jdbc.update("update property_ownerships set verification_state = 'UNVERIFIED' where property_id = ?", ended.home());
		assertTrue(blockOk(sale, lead).path("readiness").path("reasons").toString().contains("OWNER_NOT_CONFIRMED"));

		assertRestored(lead);

		JsonNode block = blockOk(sale, lead);
		assertEquals("USABLE", block.path("readiness").path("state").asString());
		assertEquals("CHECKED", block.path("paperOwner").path("state").asString());
		assertEquals(List.of(new TreeMap<>(Map.of("party_id", ended.party(), "verification_state", "VERIFIED"))),
				jdbc.queryForList("select party_id, verification_state from property_ownerships where property_id = ?", ended.home())
						.stream().map(TreeMap::new).toList());
		assertEquals(1, restorationsOf(lead));
		assertEquals(1, count("select count(*) from inventory_intake_events where intake_id = ? and action = 'RESTORATION'",
				intakeId(lead)));
		new UnitIntakeParity(unitIntakes, readiness, jdbc).check(lead);
	}

	/** A new check without a stop before it: the evidence of the result was only replaced. */
	@Test
	void restore_paper_afterEvidenceEnded_ok() throws Exception {
		Passed passed = house(unique("Restore Voided"));
		completedOnPaper(passed, NAME, recordPhone());
		String lead = passed.leadId();
		String party = partyOf(lead);
		voided(proofInForce(lead));
		paperOwners().accepted(intakeId(lead), party, Instant.now().minusSeconds(60));

		assertRestored(lead);
	}

	private interface Change {
		void on(PaperOwnerFixture paper, Ended ended) throws Exception;
	}

	@Test
	void restore_paper_eachReason() throws Exception {
		Map<String, Change> changes = new TreeMap<>(Map.of(
				"no evidence", (paper, ended) -> voided(proofInForce(ended.leadId())),
				"evidence that waits", (paper, ended) -> paper.waiting(intakeId(ended.leadId()), ended.party()),
				"a staff phone", (paper, ended) -> becomesStaffPhone((String) party(ended.party()).get("phone")),
				"a recheck", (paper, ended) -> paper.recheck(ended.party(), Instant.now()),
				"a stopped record", (paper, ended) -> paper.stopAll(ended.party()),
				"evidence of another record", (paper, ended) -> paper.accepted(intakeId(ended.leadId()), paper.record(recordPhone()),
						Instant.now().minusSeconds(60))));
		for (Map.Entry<String, Change> change : changes.entrySet()) {
			Ended ended = provedAgain("Restore Reason", recordPhone());
			change.getValue().on(paperOwners(), ended);

			Result answer = restore(ended.leadId());

			assertEquals(409, answer.status(), change.getKey() + " " + answer.rawBody());
			assertEquals(CLOSED, answer.body().path("code").asString(), change.getKey());
			assertEquals(ended.proof(), intakeRow(ended.leadId()).get("proof_id"), change.getKey());
			assertEquals(0, restorationsOf(ended.leadId()), change.getKey());
		}
	}

	/** The landlord stopped this result, or the result of another lead on the home, after the call. */
	@Test
	void restore_paper_callBeforeTheStop_409() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Ended here = withdrawn("Restore Early Call", recordPhone(), Instant.now().minusSeconds(3600));
		paper.accepted(intakeId(here.leadId()), here.party(), Instant.now().minusSeconds(7200));
		assertNotRestored(409, CLOSED, here);
		paper.accepted(intakeId(here.leadId()), here.party(), Instant.now().minusSeconds(60));
		assertRestored(here.leadId());

		String phone = recordPhone();
		Passed first = house(unique("Restore Other Lead"));
		String home = completedOnPaper(first, NAME, phone).path("propertyId").asString();
		Passed second = house(streetOf(home));
		acceptedEvidence(second, NAME, phone);
		readyToLink(second, home);
		completed(second.leadId());
		String secondProof = proofInForce(second.leadId());
		Ended ended = new Ended(first, home, proofInForce(first.leadId()), partyOf(first.leadId()));
		paper.withdraw(ended.proof(), Instant.now().minusSeconds(3600));
		paper.accepted(intakeId(first.leadId()), ended.party(), Instant.now().minusSeconds(60));
		paper.withdraw(secondProof, Instant.now());
		assertNotRestored(409, CLOSED, ended);
		paper.withdraw(secondProof, Instant.now().minusSeconds(600));
		assertRestored(first.leadId());
	}

	@Test
	void restore_paper_disputed_409() throws Exception {
		Ended ended = provedAgain("Restore Disputed", recordPhone());
		Passed rival = house(streetOf(ended.home()));
		onAccountPath(() -> {
			checked(rival, owner());
			return createTarget(rival.leadId(), null);
		});
		assertEquals("CASE_OPEN", blockOk(sale, rival.leadId()).path("status").asString());

		assertNotRestored(409, "INTAKE_DISPUTED", ended);
	}

	@Test
	void restore_paper_byManager_403() throws Exception {
		Ended ended = provedAgain("Restore Manager", recordPhone());

		for (TestUser caller : List.of(leader, manager, admin)) {
			assertRefused(403, "INTAKE_NOT_ASSIGNEE", restore(caller, ended.leadId(), versionOf(caller, ended.leadId())));
		}
		assertRefused(404, "NOT_FOUND", restore(otherSale, ended.leadId(), versionOf(sale, ended.leadId())));
		assertEquals(ended.proof(), intakeRow(ended.leadId()).get("proof_id"));
	}

	@Test
	void restore_paper_staleVersion_409() throws Exception {
		Ended ended = provedAgain("Restore Stale", recordPhone());
		long version = versionOf(sale, ended.leadId());

		assertNothingStored(409, "CONCURRENT_MODIFICATION", ended.leadId(), () -> restore(sale, ended.leadId(), version - 1));
	}
}
