package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;

/**
 * The commands of an account's confirmation on a row that stands on evidence on paper (property-create paper-owner spec 4.8,
 * 12.1): each refuses it, or leaves it as it is. Needs Docker.
 */
class PaperProofOnAccountPathApiPostgresTest extends IntakeApiTestBase {

	@Override
	String phonePrefix() {
		return "0836";
	}

	private Map<String, Object> proof(String proofId) {
		return jdbc.queryForMap("select * from inventory_owner_proofs where id = ?", proofId);
	}

	private String intakeId(String leadId) {
		return (String) intakeRow(leadId).get("id");
	}

	/** A house with its space selected and nothing asked yet. */
	private Passed selectedHouse(String text) throws Exception {
		Passed passed = house(unique(text));
		selected(passed.leadId(), passed.spaceIds());
		return passed;
	}

	private void assertRequestRefused(String leadId, String proofId) throws Exception {
		Map<String, Object> before = proof(proofId);
		int requests = count("select count(*) from inventory_owner_requests where intake_id = ?", intakeId(leadId));

		assertRefused(409, "OWNER_PATH_CLOSED", requestOwner(sale, leadId, "nobody@example.com", versionOf(sale, leadId)));

		assertEquals(requests, count("select count(*) from inventory_owner_requests where intake_id = ?", intakeId(leadId)));
		assertEquals(before, proof(proofId));
	}

	@Test
	void request_paperInForceOrPaperResult_409() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String party = paper.record(recordPhone());
		Instant called = Instant.now().minusSeconds(3600);
		Passed waiting = selectedHouse("Request Waiting");
		assertRequestRefused(waiting.leadId(), paper.waiting(intakeId(waiting.leadId()), party));
		Passed accepted = selectedHouse("Request Accepted");
		assertRequestRefused(accepted.leadId(), paper.accepted(intakeId(accepted.leadId()), party, called));
		Passed result = house(unique("Request Result"));
		createdHouse(result, owner());
		String named = paper.paperResult(result.leadId(), party, called);
		paper.withdraw(named, called.plusSeconds(600));
		assertRequestRefused(result.leadId(), named);
	}

	@Test
	void confirm_paperInForce_refused() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed passed = selectedHouse("Confirm Beside Paper");
		TestUser owner = owner();
		Issued issued = issued(passed.leadId(), address(owner));
		String waiting = paper.waiting(intakeId(passed.leadId()), paper.record(recordPhone()));
		Map<String, Object> before = proof(waiting);

		assertRefused(400, "CONFIRMATION_INVALID", details(owner, issued.requestId(), issued.code()));
		assertRefused(400, "CONFIRMATION_INVALID",
				confirm(owner, issued.requestId(), issued.code(), passwordOf(owner), STATEMENT));

		assertEquals(before, proof(waiting));
		assertEquals(1, count("select count(*) from inventory_owner_proofs where intake_id = ?", intakeId(passed.leadId())));
	}

	@Test
	void checkCommands_paperProof_409() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String party = paper.record(recordPhone());
		Passed waits = selectedHouse("Check Waiting");
		String waiting = paper.waiting(intakeId(waits.leadId()), party);
		Passed checked = selectedHouse("Check Accepted");
		String accepted = paper.accepted(intakeId(checked.leadId()), party, Instant.now().minusSeconds(3600));

		for (Map.Entry<String, String> row : Map.of(waits.leadId(), waiting, checked.leadId(), accepted).entrySet()) {
			String leadId = row.getKey();
			Map<String, Object> before = proof(row.getValue());
			assertRefused(409, "OWNER_PATH_CLOSED", context(manager, leadId));
			assertRefused(409, "OWNER_PATH_CLOSED", startCheck(manager, leadId, row.getValue(), "Called", versionOf(manager, leadId)));
			assertRefused(409, "OWNER_PATH_CLOSED", refuse(manager, leadId, row.getValue(), "Stranger", versionOf(manager, leadId)));
			assertEquals(before, proof(row.getValue()));
		}
	}

	/** The manager's signal for other owners on the phone also counts a landlord record: by its live proof, or by its home. */
	@Test
	void context_otherLeadOfARecord_countsAsAnotherOwner() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Instant called = Instant.now().minusSeconds(3600);
		Passed mine = house(unique("Signals Mine"));
		proved(mine, owner());
		Passed proofOnly = selectedHouse("Signals Proof");
		paper.accepted(intakeId(proofOnly.leadId()), paper.record(recordPhone()), called);
		Passed home = house(unique("Signals Home"));
		createdHouse(home, owner());
		paper.withdraw(paper.paperResult(home.leadId(), paper.record(recordPhone()), called), called.plusSeconds(600));
		Passed unknown = house(unique("Signals Unknown"));
		createdHouse(unknown, owner());
		String ended = paper.record(recordPhone());
		paper.withdraw(paper.paperResult(unknown.leadId(), ended, called), called.plusSeconds(600));
		jdbc.update("update property_ownerships set valid_from = ?, valid_to = ? where party_id = ?", today().minusDays(9),
				today().minusDays(1), ended);
		for (Passed other : List.of(proofOnly, home, unknown)) {
			jdbc.update("update owner_leads set phone_normalized = (select phone_normalized from owner_leads where id = ?)"
					+ " where id = ?", mine.leadId(), other.leadId());
		}

		Result answer = context(manager, mine.leadId());

		assertEquals(200, answer.status(), answer.rawBody());
		JsonNode signals = answer.body().path("signals");
		assertEquals(3, signals.path("otherOpenLeadsOfPhone").asInt(), answer.rawBody());
		assertEquals(2, signals.path("otherOwnersOnPhone").asInt(), "an owner that is not known counts as nobody else");
	}

	private JsonNode assertOwnerFieldsNone(String leadId) throws Exception {
		JsonNode block = blockOk(sale, leadId);
		assertEquals("NONE", block.path("ownerState").asString(), block.toString());
		assertEquals("NONE", block.path("ownerCheck").asString(), block.toString());
		return block;
	}

	@Test
	void block_paperProof_ownerFieldsNone() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String party = paper.record(recordPhone());
		Instant called = Instant.now().minusSeconds(3600);
		Passed waiting = selectedHouse("Block Waiting");
		paper.waiting(intakeId(waiting.leadId()), party);
		assertEquals("AWAITING_OWNER", assertOwnerFieldsNone(waiting.leadId()).path("status").asString());
		Passed accepted = selectedHouse("Block Accepted");
		paper.accepted(intakeId(accepted.leadId()), party, called);
		assertOwnerFieldsNone(accepted.leadId());

		Passed result = house(unique("Block Result"));
		createdHouse(result, owner());
		String named = paper.paperResult(result.leadId(), party, called);
		assertOwnerFieldsNone(result.leadId());
		paper.withdraw(named, called.plusSeconds(600));
		int asked = jdbc.update("update inventory_owner_requests set consumed_at = null, voided_at = ?, expires_at = ?"
						+ " where intake_id = ?", Timestamp.from(Instant.now()), Timestamp.from(Instant.now().plusSeconds(86_400)),
				intakeId(result.leadId()));
		assertEquals(1, asked);
		assertEquals("COMPLETED", assertOwnerFieldsNone(result.leadId()).path("status").asString());
	}

	/** Search, target and restoration still ask for the checked proof of an account. */
	@Test
	void gate_acceptedPaper_staysClosed() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String party = paper.record(recordPhone());
		Instant called = Instant.now().minusSeconds(3600);
		Passed open = selectedHouse("Gate Open");
		paper.accepted(intakeId(open.leadId()), party, called);
		assertRefused(409, "OWNER_PROOF_REQUIRED", search(sale, open.leadId(), "q=abc"));
		assertRefused(409, "OWNER_PROOF_REQUIRED", createTarget(open.leadId(), null));

		Passed result = house(unique("Gate Result"));
		createdHouse(result, owner());
		paper.withdraw(paper.paperResult(result.leadId(), party, called), called.plusSeconds(600));
		String again = paper.accepted(intakeId(result.leadId()), party, called.plusSeconds(1200));
		Result restored = api.post(sale, base(result.leadId()) + "/restoration",
				Map.of("expectedVersion", versionOf(sale, result.leadId())));
		assertRefused(409, "OWNER_PROOF_REQUIRED", restored);
		assertEquals("DONE", proof(again).get("owner_check"));
	}

	@Test
	void newSelection_voidsPaper() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed passed = fixture.parts(leader, sale, "WHOLE_BUILDING", unique("Paper Reselect"), "P101", "P102");
		selected(passed.leadId(), List.of(passed.spaceIds().get(0)));
		String waiting = paper.waiting(intakeId(passed.leadId()), paper.record(recordPhone()));
		Map<String, Object> before = proof(waiting);

		JsonNode block = selected(passed.leadId(), List.of(passed.spaceIds().get(1)));

		assertEquals("DRAFT", block.path("status").asString(), block.toString());
		Map<String, Object> after = proof(waiting);
		assertNotNull(after.get("voided_at"));
		after.put("voided_at", null);
		assertEquals(before, after);
	}
}
