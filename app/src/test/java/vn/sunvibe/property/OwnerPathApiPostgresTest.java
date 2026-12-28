package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;

/** Which path an intake is on and what the commands of the account path answer, with the paper switch on (paper-owner spec 4.8). */
class OwnerPathApiPostgresTest extends LandlordApiTestBase {

	@Override
	String phonePrefix() {
		return "0839";
	}

	private String pathOf(String leadId) throws Exception {
		JsonNode path = blockOk(sale, leadId).path("ownerPath");
		return path.isNull() ? null : path.asString();
	}

	private int requestsOf(String leadId) {
		return count("select count(*) from inventory_owner_requests r join inventory_intakes i on i.id = r.intake_id"
				+ " where i.lead_id = ?", leadId);
	}

	private void assertRequestClosed(String leadId) throws Exception {
		int before = requestsOf(leadId);

		assertRefused(409, "OWNER_PATH_CLOSED", requestOwner(sale, leadId, "nobody@example.com", versionOf(sale, leadId)));

		assertEquals(before, requestsOf(leadId));
	}

	/** Withdraws the revision and surveys the same house again: the lead has no current row, then a new one. */
	private Passed surveyedAgain(Passed first) throws Exception {
		fixture.requalify(leader, first.checklistId(), "OTHER");
		return fixture.revisit(leader, sale, first.leadId(), "WHOLE", "HOUSE", unique("Surveyed Again"), "A1");
	}

	@Test
	void newIntake_isPaper_requestRefused() throws Exception {
		Passed passed = house(unique("Path New"));
		assertEquals("PAPER", pathOf(passed.leadId()), "before the first selection");
		assertRequestClosed(passed.leadId());

		selected(passed.leadId(), passed.spaceIds());

		assertEquals("PAPER", pathOf(passed.leadId()));
		assertRequestClosed(passed.leadId());
		assertRefused(403, "INTAKE_NOT_ASSIGNEE", requestOwner(leader, passed.leadId(), "nobody@example.com", 0L));
	}

	@Test
	void openRequest_staysAccount() throws Exception {
		Passed passed = selectedHouse("Path Open Request");
		TestUser owner = owner();
		Issued first = onAccountPath(() -> issued(passed.leadId(), address(owner)));

		assertEquals("ACCOUNT", pathOf(passed.leadId()));
		Issued second = issued(passed.leadId(), address(owner));
		confirmed(owner, second);
		assertEquals("ACCOUNT", pathOf(passed.leadId()));
		assertEquals(200, context(manager, passed.leadId()).status());
		assertEquals(204, enter(owner, second.requestId(), started(manager, passed.leadId())).status());
		assertEquals("DONE", blockOk(sale, passed.leadId()).path("ownerCheck").asString());
		assertNotEquals(first.requestId(), second.requestId());
	}

	@Test
	void userOwnedResult_staysAccount() throws Exception {
		Passed passed = house(unique("Path User Result"));
		TestUser owner = owner();
		onAccountPath(() -> createdHouse(passed, owner));

		assertEquals("ACCOUNT", pathOf(passed.leadId()));
		assertRefused(409, "INTAKE_STATE", requestOwner(sale, passed.leadId(), address(owner), versionOf(sale, passed.leadId())));

		Passed again = surveyedAgain(passed);
		assertEquals("ACCOUNT", pathOf(again.leadId()), "no current row");
		selected(again.leadId(), again.spaceIds());
		assertEquals("ACCOUNT", pathOf(again.leadId()), "a new row of a lead with a result");
		issued(again.leadId(), address(owner));
	}

	@Test
	void paperOwnedResult_isPaper() throws Exception {
		Passed passed = house(unique("Path Paper Result"));
		onAccountPath(() -> createdHouse(passed, owner()));
		paperOwners().paperResult(passed.leadId(), paperOwners().record(recordPhone()), Instant.now().minusSeconds(3600));

		assertEquals("PAPER", pathOf(passed.leadId()));
		assertRequestClosed(passed.leadId());

		Passed again = surveyedAgain(passed);
		selected(again.leadId(), again.spaceIds());
		assertEquals("PAPER", pathOf(again.leadId()));
		assertRequestClosed(again.leadId());
		assertEquals("PAPER", onAccountPath(() -> pathOf(again.leadId())), "the switch moves no home to an account");
		onAccountPath(() -> {
			assertRequestClosed(again.leadId());
			return null;
		});
	}

	@Test
	void unknownOwner_noPath_commandsClosed() throws Exception {
		Passed passed = house(unique("Path Unknown Owner"));
		onAccountPath(() -> createdHouse(passed, owner()));
		String propertyId = (String) intakeRow(passed.leadId()).get("result_property_id");
		jdbc.update("update properties set owner_id = null where id = ?", propertyId);
		jdbc.update("update property_ownerships set valid_from = ?, valid_to = ? where property_id = ?", today().minusDays(9),
				today().minusDays(1), propertyId);

		JsonNode block = blockOk(sale, passed.leadId());

		assertTrue(block.has("ownerPath") && block.path("ownerPath").isNull(), block.toString());
		assertRequestClosed(passed.leadId());
	}

	/** The confirmation ended with the lock, and the home cannot be read at all: a request binds nobody, as before; no evidence. */
	@Test
	void homeGone_requestAsBefore_evidenceRefused() throws Exception {
		Passed passed = house(unique("Path Home Gone"));
		TestUser owner = owner();
		onAccountPath(() -> createdHouse(passed, owner));
		String propertyId = (String) intakeRow(passed.leadId()).get("result_property_id");
		for (String status : List.of("LOCK", "ACTIVE")) {
			jdbc.update("update users set user_status = ? where id = ?", status, owner.userId());
		}
		for (String table : List.of("property_ownerships", "units")) {
			jdbc.update("delete from " + table + " where property_id = ?", propertyId);
		}
		jdbc.update("delete from properties where id = ?", propertyId);

		assertRefused(409, "OWNER_PATH_CLOSED", record(passed.leadId(), "Path Landlord", recordPhone()));

		Issued issued = issued(passed.leadId(), address(owner));
		assertNull(jdbc.queryForObject("select target_user_id from inventory_owner_requests where id = ?", String.class,
				issued.requestId()));
	}

	/** The same for a result on paper: an account can never answer for it, on the result and on a later intake of the lead. */
	@Test
	void homeGone_paperResult_requestRefused() throws Exception {
		Passed passed = house(unique("Path Paper Home Gone"));
		String lead = passed.leadId();
		TestUser owner = owner();
		String propertyId = completedOnPaper(passed, "Path Landlord", recordPhone()).path("propertyId").asString();
		voided(proofInForce(lead));
		for (String table : List.of("property_ownerships", "units")) {
			jdbc.update("delete from " + table + " where property_id = ?", propertyId);
		}
		jdbc.update("delete from properties where id = ?", propertyId);

		assertNothingStored(409, "OWNER_PATH_CLOSED", lead, () -> requestOwner(sale, lead, address(owner), versionOf(sale, lead)));

		Passed again = surveyedAgain(passed);
		selected(lead, again.spaceIds());
		assertEquals("DRAFT", intakeRow(lead).get("status"));
		assertNothingStored(409, "OWNER_PATH_CLOSED", lead, () -> requestOwner(sale, lead, address(owner), versionOf(sale, lead)));
		assertEquals(0, count("select count(*) from inventory_owner_requests r"
				+ " join inventory_intakes i on i.id = r.intake_id where i.lead_id = ?", lead));
	}

	@Test
	void accountCheckCommands_onPaperRow_409() throws Exception {
		TestUser twoRoles = staff("Path Two Roles", "SALE", "SALES_MANAGER");
		Passed passed = selectedHouse("Path Account Check");
		String proof = paperOwners().waiting(intakeId(passed.leadId()), paperOwners().record(recordPhone()));
		Long version = versionOf(sale, passed.leadId());

		assertRefused(409, "OWNER_PATH_CLOSED", context(manager, passed.leadId()));
		assertRefused(409, "OWNER_PATH_CLOSED", startCheck(manager, passed.leadId(), proof, "Called", version));
		assertRefused(409, "OWNER_PATH_CLOSED", refuse(manager, passed.leadId(), proof, "Stranger", version));

		fixture.checklists().reassign(leader, passed.leadId(), twoRoles);
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", context(twoRoles, passed.leadId()));
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", startCheck(twoRoles, passed.leadId(), proof, "Called", version));
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", refuse(twoRoles, passed.leadId(), proof, "Stranger", version));
	}

	// ==================== whether evidence can be recorded now ====================

	private static final String NAME = "Nguyễn Thị Đường";

	/** A lead with a selection and a ready gate, whom its evidence would name, and whether it can be recorded. */
	private record Road(String leadId, String phone, boolean takes) {
	}

	/** Every place an intake can stand at between its selection and the end of its evidence. */
	private Map<String, Road> roads() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Instant called = Instant.now().minusSeconds(7200);
		Instant stop = called.plusSeconds(3600);
		Map<String, Road> roads = new LinkedHashMap<>();
		roads.put("nothing yet", new Road(selectedHouse("Road Nothing").leadId(), recordPhone(), true));
		Passed asked = selectedHouse("Road Asked");
		onAccountPath(() -> issued(asked.leadId(), address(owner())));
		roads.put("an account was asked", new Road(asked.leadId(), recordPhone(), true));
		Passed confirmed = house(unique("Road Confirmed"));
		onAccountPath(() -> proved(confirmed, owner()));
		roads.put("an account confirmed", new Road(confirmed.leadId(), recordPhone(), true));
		Passed ofAccount = house(unique("Road Account Result"));
		onAccountPath(() -> createdHouse(ofAccount, owner()));
		roads.put("the result of an account", new Road(ofAccount.leadId(), recordPhone(), false));

		String waits = recordPhone();
		String waiting = selectedHouse("Road Waiting").leadId();
		recorded(waiting, NAME, waits);
		roads.put("paper waits", new Road(waiting, waits, true));
		String refusedPhone = recordPhone();
		String refused = selectedHouse("Road Refused").leadId();
		recorded(refused, NAME, refusedPhone);
		paperRefused(manager, refused, "OTHER");
		roads.put("paper was refused", new Road(refused, refusedPhone, true));
		roads.put("paper stands", accepted("Road Standing", called, (party, lead) -> { }, false));
		roads.put("paper stands, the contact is checked again",
				accepted("Road Recheck", called, (party, lead) -> paper.recheck(party, stop), false));
		roads.put("the landlord stopped everything", accepted("Road Stopped", called, (party, lead) -> paper.stopAll(party, lead, stop), true));
		roads.put("the paper was withdrawn", accepted("Road Withdrawn", called,
				(party, lead) -> paper.withdraw(proofInForce(lead), stop), true));

		Passed left = house(unique("Road Account Left"));
		TestUser account = owner();
		Issued issued = onAccountPath(() -> proved(left, account));
		String leftPhone = recordPhone();
		recorded(left.leadId(), NAME, leftPhone);
		accepted(manager, left.leadId());
		assertEquals(204, withdraw(account, issued.requestId(), passwordOf(account)).status());
		roads.put("paper stands, and the account withdrew after it", new Road(left.leadId(), leftPhone, true));

		Passed stopped = house(unique("Road Account Stopped"));
		TestUser leaving = owner();
		Issued ofLeaving = onAccountPath(() -> proved(stopped, leaving));
		String stoppedPhone = recordPhone();
		recorded(stopped.leadId(), NAME, stoppedPhone);
		accepted(manager, stopped.leadId());
		readyToComplete(stopped);
		completed(stopped.leadId());
		assertEquals(204, withdraw(leaving, ofLeaving.requestId(), passwordOf(leaving)).status());
		roads.put("an account stopped the result on paper", new Road(stopped.leadId(), stoppedPhone, true));

		String resultPhone = recordPhone();
		Passed result = house(unique("Road Paper Result"));
		onAccountPath(() -> createdHouse(result, owner()));
		paper.paperResult(result.leadId(), paper.record(resultPhone), called);
		roads.put("the result on paper stands", new Road(result.leadId(), resultPhone, false));
		TwoLeads paused = twoLeadsOneHome("Road Paused", called);
		paper.withdraw(paused.secondProof(), stop);
		roads.put("another lead's withdrawal holds the home", new Road(paused.first().leadId(), paused.phone(), true));
		TwoLeads ended = twoLeadsOneHome("Road Pause Over", called);
		paper.withdraw(ended.secondProof(), stop);
		paper.accepted(intakeId(ended.second().leadId()), ended.party(), stop.plusSeconds(60));
		roads.put("that withdrawal is over", new Road(ended.first().leadId(), ended.phone(), false));
		return roads;
	}

	/** What becomes of accepted evidence; it is given the record and the lead. */
	private interface Later {
		void happens(String party, String leadId) throws Exception;
	}

	private Road accepted(String text, Instant called, Later later, boolean takes) throws Exception {
		String phone = recordPhone();
		String party = paperOwners().record(phone);
		String lead = selectedHouse(text).leadId();
		paperOwners().accepted(intakeId(lead), party, called);
		later.happens(party, lead);
		return new Road(lead, phone, takes);
	}

	private boolean takesEvidence(TestUser reader, String leadId) throws Exception {
		JsonNode takes = blockOk(reader, leadId).path("takesEvidence");
		assertTrue(takes.isBoolean(), "true or false on every row");
		return takes.asBoolean();
	}

	@Test
	void block_takesEvidence_eachPath() throws Exception {
		for (Map.Entry<String, Road> road : roads().entrySet()) {
			String lead = road.getValue().leadId();
			assertEquals(road.getValue().takes(), takesEvidence(sale, lead), road.getKey());
			assertEquals(road.getValue().takes(), takesEvidence(manager, lead), road.getKey());
			assertFalse(onAccountPath(() -> takesEvidence(sale, lead)), "the switch is off: " + road.getKey());
		}
		assertTrue(takesEvidence(sale, house(unique("Road No Selection")).leadId()), "the block says that a selection is missing");
	}

	/** The field and the command give one answer, so no form is shown that the command refuses. */
	@Test
	void block_takesEvidence_sameAsTheCommand() throws Exception {
		for (Map.Entry<String, Road> road : roads().entrySet()) {
			Road at = road.getValue();
			boolean takes = takesEvidence(sale, at.leadId());

			Result answer = record(at.leadId(), NAME, at.phone());

			assertEquals(takes ? 200 : 409, answer.status(), road.getKey() + ": " + answer.rawBody());
		}
	}
}
