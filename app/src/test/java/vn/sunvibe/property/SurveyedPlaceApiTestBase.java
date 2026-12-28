package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.domain.policy.intake.AddressNormalizer;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/** Homes that no intake made, leads that were surveyed elsewhere and link to them, and the cases that ask about it. */
abstract class SurveyedPlaceApiTestBase extends CaseAnswerApiTestBase {

	static final String WARD_NAME = "Hải Châu";

	/** A home of this account, stored at this address, with one unit; no intake made it. */
	String homeAt(String address, TestUser owner) {
		String id = property(owner.userId(), WARD, WARD_NAME, address, "HOUSE", AddressNormalizer.normalize(address));
		ownership(id, owner.userId());
		unit(id, "U" + SEQUENCE.incrementAndGet(), "AVAILABLE");
		return id;
	}

	/** A house surveyed here, whose owner has confirmed and is checked. */
	Passed checkedHouse(String address, TestUser owner) throws Exception {
		Passed passed = house(address);
		onAccountPath(() -> checked(passed, owner));
		return passed;
	}

	/** The lead links to this home and completes; where the places differ, a manager says first that they are one home. */
	void linked(Passed passed, String home) throws Exception {
		linked(passed, home, List.of(unitOf(home)));
	}

	void linked(Passed passed, String home, List<String> units) throws Exception {
		Result chosen = linkTarget(passed.leadId(), home, passed.spaceIds(), units);
		SurveyApiTestSupport.ok(chosen);
		if ("CASE_OPEN".equals(chosen.body().path("status").asString())) {
			ruled(caseOf(passed, "LINK_PLACE"), "SAME_ASSET", null);
		}
		available(passed.leadId(), passed.spaceIds(), "VACANT");
		completed(passed.leadId());
	}

	/** The latest case of this signal that names the lead's intake on either side. */
	String caseOf(Passed passed, String signal) {
		String intake = intakeId(passed.leadId());
		return jdbc.queryForObject("select id from inventory_duplicate_cases where signal = ? and (intake_id = ? or"
				+ " candidate_intake_id = ?) order by created_at desc, id desc limit 1", String.class, signal, intake, intake);
	}

	/** The manager rules on the case; the answer must be 200. */
	Result ruled(String caseId, String outcome, String proceedingOrNull) throws Exception {
		Result answer = decide(manager, caseId, decision(caseId, outcome, proceedingOrNull, null));
		SurveyApiTestSupport.ok(answer);
		return answer;
	}

	/** The ids on every page of this reader's list; the pages hold as many as the total says. */
	List<String> listedIds(TestUser reader, String status) throws Exception {
		List<String> ids = new ArrayList<>();
		for (int page = 0; ; page++) {
			Result answer = api.get(reader, CASES + "?status=" + status + "&size=50&page=" + page);
			SurveyApiTestSupport.ok(answer);
			if (answer.body().path("items").isEmpty()) {
				assertEquals(ids.size(), answer.body().path("totalElements").asInt());
				return ids;
			}
			answer.body().path("items").forEach(item -> ids.add(item.path("caseId").asString()));
		}
	}
}
