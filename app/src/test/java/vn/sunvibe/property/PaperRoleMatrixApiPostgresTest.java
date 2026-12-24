package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.net.http.HttpRequest;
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
		return api.send(api.request(caller, path).header("Content-Type", "application/json")
				.PUT(HttpRequest.BodyPublishers.ofString("{no json")).build());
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
}
