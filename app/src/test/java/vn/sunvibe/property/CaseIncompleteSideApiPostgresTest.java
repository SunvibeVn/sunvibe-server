package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.domain.policy.intake.AddressNormalizer;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * A home that no intake made is a complete side of a duplicate case. Needs Docker.
 */
class CaseIncompleteSideApiPostgresTest extends CaseAnswerApiTestBase {

	private static final String WARD_NAME = "Hải Châu";

	@Override
	String phonePrefix() {
		return "0961";
	}

	/** The ids on every page; the pages hold as many as the total says. */
	private List<String> listed(TestUser reader, String status) throws Exception {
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

	@Test
	void list_homeThatNoIntakeMade_listedAndOpened() throws Exception {
		String street = unique("Legacy Street");
		TestUser owner = owner();
		String home = property(owner.userId(), WARD, WARD_NAME, street, "HOUSE", AddressNormalizer.normalize(street));
		ownership(home, owner.userId());
		Passed waiting = waiting("Legacy Home", paperOwners().record(recordPhone()), 7200);
		String caseId = openCase(waiting.leadId(), new Home(home, null, null));

		assertTrue(listed(manager, "OPEN").contains(caseId));
		SurveyApiTestSupport.ok(api.get(manager, CASES + "/" + caseId));
	}
}
