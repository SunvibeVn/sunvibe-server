package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpRequest;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/** Who records and who reads a landlord on paper (property-create paper-owner spec 5.1), a user of each role. Needs Docker. */
class PaperRoleMatrixApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Vai Trò";
	private static final List<String> OUTSIDE = List.of("TENANT", "CUSTOMER", "OWNER", "LISTING_REVIEWER");

	@Override
	String phonePrefix() {
		return "0843";
	}

	private int evidences(String leadId) {
		return count("select count(*) from inventory_owner_proofs where lead_id = ?", leadId);
	}

	@Test
	void evidence_byRole() throws Exception {
		Passed passed = selectedHouse("Role Evidence");
		String lead = passed.leadId();
		String phone = recordPhone();
		Map<String, Object> body = evidence(NAME, phone, versionOf(sale, lead));

		for (String role : OUTSIDE) {
			assertEquals(403, record(survey.user("Role " + role, role), lead, body).status(), role);
		}
		for (TestUser caller : List.of(leader, manager, admin)) {
			assertRefused(403, "INTAKE_NOT_ASSIGNEE", record(caller, lead, body));
		}
		assertRefused(404, "NOT_FOUND", record(otherSale, lead, body));
		assertEquals(401, api.put(null, base(lead) + "/landlord-evidence", body).status());
		assertEquals(0, attempts(lead), "nobody but the assignee uses up an attempt");
		assertEquals(0, evidences(lead));
		assertEquals(List.of(), recordsWith(phone));

		SurveyApiTestSupport.ok(record(sale, lead, body));
	}

	/** A role that is refused learns nothing about the body, and the body is not read. */
	@Test
	void evidence_roleBeforeBody() throws Exception {
		Passed passed = selectedHouse("Role Before Body");
		String path = base(passed.leadId()) + "/landlord-evidence";

		for (String role : OUTSIDE) {
			TestUser caller = survey.user("Body " + role, role);
			Result answer = notJson(caller, path);
			assertEquals(403, answer.status(), role + ": " + answer.rawBody());
			assertFalse(answer.rawBody().contains("MALFORMED_REQUEST"), answer.rawBody());
		}
		assertRefused(400, "MALFORMED_REQUEST", notJson(sale, path));
	}

	private Result notJson(TestUser caller, String path) throws Exception {
		return notJson(caller, path, "PUT");
	}

	private Result notJson(TestUser caller, String path, String method) throws Exception {
		return api.send(api.request(caller, path).header("Content-Type", "application/json")
				.method(method, HttpRequest.BodyPublishers.ofString("{no json")).build());
	}

	/** SALES_MANAGER and ADMIN check, SUPER_ADMIN by the hierarchy; the assignee, a leader and everybody outside do not. */
	@Test
	void check_byRole() throws Exception {
		String lead = selectedHouse("Role Check").leadId();
		recorded(lead, NAME, recordPhone());
		String proof = (String) evidenceInForce(lead).get("id");

		for (Map.Entry<String, CheckCall> path : checkPaths().entrySet()) {
			for (String role : OUTSIDE) {
				assertEquals(403, path.getValue().send(survey.user("Check " + role, role), lead, proof).status(), path.getKey() + " " + role);
			}
			for (TestUser caller : List.of(sale, otherSale, leader)) {
				Result answer = path.getValue().send(caller, lead, proof);
				assertEquals(403, answer.status(), path.getKey());
				assertFalse(answer.rawBody().contains("OWNER_CHECK_NOT_ALLOWED"), "the role ends it: " + answer.rawBody());
			}
			assertEquals(401, path.getValue().send(null, lead, proof).status(), path.getKey());
			assertEquals(0, accessRows(lead, "PAPER_CHECK_DENIED"));
			for (TestUser caller : List.of(manager, admin, staff("Check Super", "SUPER_ADMIN"))) {
				Result answer = path.getValue().send(caller, lead, proof);
				assertTrue(answer.status() == 200 || answer.status() == 409, path.getKey() + " " + answer.rawBody());
			}
		}
	}

	@Test
	void check_roleBeforeBody() throws Exception {
		String lead = selectedHouse("Role Check Body").leadId();

		for (String path : checkPaths().keySet()) {
			if (path.equals("paper-check-context")) {
				continue;
			}
			for (TestUser caller : List.of(sale, leader, survey.user("Check Body Outside", "TENANT"))) {
				Result answer = notJson(caller, base(lead) + "/" + path, "POST");
				assertEquals(403, answer.status(), path + " " + answer.rawBody());
				assertFalse(answer.rawBody().contains("MALFORMED_REQUEST"), answer.rawBody());
			}
			assertRefused(400, "MALFORMED_REQUEST", notJson(manager, base(lead) + "/" + path, "POST"));
		}
	}

	/** Only SALES_MANAGER and ADMIN correct, SUPER_ADMIN by the hierarchy; who works the lead records again instead. */
	@Test
	void corrections_byRole() throws Exception {
		String lead = selectedHouse("Role Correct").leadId();
		String party = paperOwners().record(recordPhone());
		paperOwners().accepted(intakeId(lead), party, Instant.now().minusSeconds(3600));

		for (String role : OUTSIDE) {
			assertEquals(403, correct(survey.user("Correct " + role, role), lead, correction(lead)).status(), role);
		}
		for (TestUser caller : List.of(sale, otherSale, leader)) {
			assertEquals(403, correct(caller, lead, correction(lead)).status(), caller.userId());
		}
		assertEquals(401, correct(null, lead, correction(lead)).status());
		assertEquals(1, evidences(lead));

		for (TestUser caller : List.of(manager, admin, staff("Correct Super", "SUPER_ADMIN"))) {
			assertEquals(caller.userId(), proofRow(corrected(caller, lead)).get("recorded_by_user_id"));
			paperOwners().accepted(intakeId(lead), party, Instant.now());
		}
	}

	/** The same for the contact of the landlord; what they were refused for is never the lead. */
	@Test
	void contact_byRole() throws Exception {
		String lead = selectedHouse("Role Contact").leadId();
		String proof = paperOwners().accepted(intakeId(lead), paperOwners().record(recordPhone()), Instant.now().minusSeconds(3600));

		for (String role : OUTSIDE) {
			assertEquals(403, changeContact(survey.user("Contact " + role, role), lead, contact(proof, "Role Outside", null)).status(),
					role);
		}
		for (TestUser caller : List.of(sale, otherSale, leader)) {
			assertEquals(403, changeContact(caller, lead, contact(proof, "Role Staff", null)).status(), caller.userId());
		}
		assertEquals(401, changeContact(null, lead, contact(proof, "Role Nobody", null)).status());
		assertEquals(0, accessRows(lead, "LANDLORD_CONTACT_TRIED"));
		assertEquals(0, accessRows(lead, "PAPER_CHECK_DENIED"));

		int number = 0;
		for (TestUser caller : List.of(manager, admin, staff("Contact Super", "SUPER_ADMIN"))) {
			String typed = "Role Name " + "ABC".charAt(number++);
			contactChanged(caller, lead, typed, null);
			assertEquals(caller.userId(), party(partyOf(lead)).get("pending_name_by_user_id"), typed);
		}
	}

	@Test
	void release_byRole() throws Exception {
		String lead = selectedHouse("Role Release").leadId();
		String phone = recordPhone();
		String record = paperOwners().record(phone);
		String proof = paperOwners().accepted(intakeId(lead), record, Instant.now().minusSeconds(3600));

		for (String role : OUTSIDE) {
			assertEquals(403, releasePhone(survey.user("Release " + role, role), lead, phoneRelease(proof)).status(), role);
		}
		for (TestUser caller : List.of(sale, otherSale, leader)) {
			assertEquals(403, releasePhone(caller, lead, phoneRelease(proof)).status(), caller.userId());
		}
		assertEquals(401, releasePhone(null, lead, phoneRelease(proof)).status());
		assertEquals(phone, party(record).get("phone"));

		for (TestUser caller : List.of(manager, admin, staff("Release Super", "SUPER_ADMIN"))) {
			phoneReleased(caller, lead);
			assertNull(party(record).get("phone"));
			paperOwners().phone(record, phone);
		}
	}

	@Test
	void takeBack_byRole() throws Exception {
		String lead = selectedHouse("Role Take Back").leadId();
		String record = paperOwners().record(recordPhone());
		String proof = paperOwners().accepted(intakeId(lead), record, Instant.now().minusSeconds(3600));
		paperOwners().leadPhoneDropped(record, lead, sale.userId());

		for (String role : OUTSIDE) {
			assertEquals(403, restoreLeadPhone(survey.user("Take Back " + role, role), lead, leadPhoneRestoration(proof)).status(), role);
		}
		for (TestUser caller : List.of(sale, otherSale, leader)) {
			assertEquals(403, restoreLeadPhone(caller, lead, leadPhoneRestoration(proof)).status(), caller.userId());
		}
		assertEquals(401, restoreLeadPhone(null, lead, leadPhoneRestoration(proof)).status());
		assertEquals(0, accessRows(lead, "PAPER_CHECK_DENIED"), "who is refused by role is no checker who had a part");

		for (TestUser caller : List.of(manager, admin, staff("Take Back Super", "SUPER_ADMIN"))) {
			SurveyApiTestSupport.ok(restoreLeadPhone(caller, lead, leadPhoneRestoration(proof)));
			paperOwners().leadPhoneDropped(record, lead, sale.userId());
		}
	}

	/** A checker, and none who worked a lead of the landlord, typed evidence that waits, or made the record (5.2, row 2). */
	@Test
	void recheck_byRoleAndExclusion() throws Exception {
		String lead = selectedHouse("Role Recheck").leadId();
		String record = paperOwners().record(recordPhone());
		String proof = paperOwners().accepted(intakeId(lead), record, Instant.now().minusSeconds(3600));
		String other = selectedHouse("Role Recheck Other").leadId();
		paperOwners().accepted(intakeId(other), record, Instant.now().minusSeconds(3600));
		String waiting = selectedHouse("Role Recheck Waiting").leadId();
		String typed = paperOwners().waiting(intakeId(waiting), record);
		contactChanged(admin, lead, "Role Recheck Name", null);

		for (String role : OUTSIDE) {
			assertEquals(403, checkContact(survey.user("Recheck " + role, role), lead, contactCheck(proof, "NEW_CONTACT")).status(), role);
		}
		for (TestUser caller : List.of(sale, otherSale, leader)) {
			assertEquals(403, checkContact(caller, lead, contactCheck(proof, "NEW_CONTACT")).status(), caller.userId());
		}
		assertEquals(401, checkContact(null, lead, contactCheck(proof, "NEW_CONTACT")).status());
		assertEquals(0, accessRows(lead, "PAPER_CHECK_DENIED"), "who is refused by role is no checker who had a part");

		TestUser elsewhere = staff("Recheck Worked Elsewhere", "SALE", "SALES_MANAGER");
		fixture.checklists().reassign(leader, other, elsewhere);
		TestUser recorder = staff("Recheck Recorded Waiting", "SALES_MANAGER");
		jdbc.update("update inventory_owner_proofs set recorded_by_user_id = ? where id = ?", recorder.userId(), typed);
		TestUser creator = staff("Recheck Made The Record", "SALES_MANAGER");
		jdbc.update("update landlord_parties set created_by_user_id = ? where id = ?", creator.userId(), record);
		for (TestUser caller : List.of(elsewhere, recorder, creator)) {
			assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", checkContact(caller, lead, contactCheck(proof, "NEW_CONTACT")));
		}
		assertEquals(3, accessRows(lead, "PAPER_CHECK_DENIED"));

		contactRechecked(staff("Recheck Super", "SUPER_ADMIN"), lead, "NEW_CONTACT");
		contactChanged(admin, lead, "Role Recheck Again", null);
		contactRechecked(manager, lead, "CHECKED_CONTACT");
	}

	@Test
	void contactPaths_roleBeforeBody() throws Exception {
		String lead = selectedHouse("Role Contact Body").leadId();
		TestUser outside = survey.user("Contact Body Outside", "TENANT");

		for (Map.Entry<String, String> path : MANAGER_PATHS.entrySet()) {
			for (TestUser caller : List.of(sale, leader, outside)) {
				Result answer = notJson(caller, base(lead) + "/" + path.getKey(), path.getValue());
				assertEquals(403, answer.status(), path.getKey() + " " + answer.rawBody());
				assertFalse(answer.rawBody().contains("MALFORMED_REQUEST"), answer.rawBody());
			}
			for (TestUser caller : List.of(manager, admin)) {
				assertRefused(400, "MALFORMED_REQUEST", notJson(caller, base(lead) + "/" + path.getKey(), path.getValue()));
			}
		}
	}

	@Test
	void evidence_afterReassignment_404() throws Exception {
		Passed passed = selectedHouse("Role Evidence Reassigned");
		String lead = passed.leadId();
		Map<String, Object> body = evidence(NAME, recordPhone(), versionOf(sale, lead));

		fixture.checklists().reassign(leader, lead, otherSale);

		assertRefused(404, "NOT_FOUND", record(sale, lead, body));
		assertEquals(0, attempts(lead));
		SurveyApiTestSupport.ok(record(otherSale, lead, body));
	}

	@Test
	void landlord_byRole() throws Exception {
		Passed passed = selectedHouse("Role Read");
		String lead = passed.leadId();
		recorded(lead, NAME, recordPhone());

		for (String role : OUTSIDE) {
			assertEquals(403, landlord(survey.user("Read " + role, role), lead).status(), role);
		}
		assertRefused(404, "NOT_FOUND", landlord(otherSale, lead));
		assertEquals(401, api.get(null, base(lead) + "/landlord").status());
		assertEquals(0, accessRows(lead, "LANDLORD_READ"));

		for (TestUser caller : List.of(sale, leader, manager, admin)) {
			assertEquals(NAME, landlordOk(caller, lead).path("fullName").asString());
		}
		assertEquals(4, accessRows(lead, "LANDLORD_READ"));
	}

	/** The record of accepted evidence: for a leader, a manager and an ADMIN who do not work the lead. */
	@Test
	void landlord_managed_byRole() throws Exception {
		String lead = selectedHouse("Role Managed").leadId();
		String proof = paperOwners().accepted(intakeId(lead), paperOwners().record(recordPhone()), Instant.now());

		for (String role : OUTSIDE) {
			assertEquals(403, landlord(survey.user("Managed " + role, role), lead, proof).status(), role);
		}
		assertRefused(404, "NOT_FOUND", landlord(otherSale, lead, proof));
		assertEquals(401, landlord(null, lead, proof).status());
		assertTrue(landlordOk(sale, lead).path("managed").isNull());
		for (TestUser caller : List.of(leader, manager, admin, staff("Managed Super", "SUPER_ADMIN"))) {
			assertEquals(proof, landlordOk(caller, lead).path("managed").path("proofId").asString());
		}
	}

	@Test
	void landlord_afterReassignment_404() throws Exception {
		Passed passed = selectedHouse("Role Read Reassigned");
		String lead = passed.leadId();
		recorded(lead, NAME, recordPhone());

		fixture.checklists().reassign(leader, lead, otherSale);

		assertRefused(404, "NOT_FOUND", landlord(sale, lead));
		assertEquals(NAME, landlordOk(otherSale, lead).path("fullName").asString(), "the next assignee goes on with the evidence");
		assertEquals(1, accessRows(lead, "LANDLORD_READ"));
	}

	/** The assignee and every manager who sees the lead record it; nobody outside reads or records anything (spec 5.1). */
	@Test
	void property_byRole() throws Exception {
		String lead = selectedHouse("Role Withdraw").leadId();
		recorded(lead, NAME, recordPhone());
		TestUser checker = staff("Withdraw Super", "SUPER_ADMIN");

		for (String role : OUTSIDE) {
			TestUser caller = survey.user("Withdraw " + role, role);
			assertEquals(403, withdrawals(caller, lead).status(), role);
			assertEquals(403, withdrawLandlord(caller, lead, withdrawal(versionOf(sale, lead))).status(), role);
		}
		assertRefused(404, "NOT_FOUND", withdrawals(otherSale, lead));
		assertRefused(404, "NOT_FOUND", withdrawLandlord(otherSale, lead, withdrawal(versionOf(sale, lead))));
		assertEquals(401, withdrawals(null, lead).status());
		assertEquals(401, withdrawLandlord(null, lead, withdrawal(0L)).status());
		assertEquals(0, withdrawalsOf(lead).size());

		List<TestUser> callers = List.of(sale, leader, manager, admin, checker);
		for (TestUser caller : callers) {
			SurveyApiTestSupport.ok(withdrawals(caller, lead));
			homeWithdrawn(caller, lead);
		}
		assertEquals(callers.stream().map(TestUser::userId).toList(),
				withdrawalsOf(lead).stream().map(row -> row.get("recorded_by_user_id")).toList());
	}

	@Test
	void withdrawals_roleBeforeBody() throws Exception {
		String path = base(selectedHouse("Role Withdraw Body").leadId()) + "/landlord-withdrawals";

		for (String role : OUTSIDE) {
			Result answer = notJson(survey.user("Withdraw Body " + role, role), path, "POST");
			assertEquals(403, answer.status(), role + ": " + answer.rawBody());
			assertFalse(answer.rawBody().contains("MALFORMED_REQUEST"), answer.rawBody());
		}
		for (TestUser caller : List.of(sale, leader, manager, admin)) {
			assertRefused(400, "MALFORMED_REQUEST", notJson(caller, path, "POST"));
		}
	}

	@Test
	void withdrawal_afterReassignment_404() throws Exception {
		String lead = selectedHouse("Role Withdraw Reassigned").leadId();
		recorded(lead, NAME, recordPhone());
		Map<String, Object> body = withdrawal(versionOf(sale, lead));

		fixture.checklists().reassign(leader, lead, otherSale);

		assertRefused(404, "NOT_FOUND", withdrawals(sale, lead));
		assertRefused(404, "NOT_FOUND", withdrawLandlord(sale, lead, body));
		SurveyApiTestSupport.ok(withdrawLandlord(otherSale, lead, body));
	}
}
