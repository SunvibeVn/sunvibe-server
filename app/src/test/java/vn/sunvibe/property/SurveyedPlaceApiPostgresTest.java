package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.domain.policy.intake.AddressNormalizer;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * A home stands where it is stored and where the leads of its completed links were surveyed (property-create intake spec 4.10,
 * SP-1 to SP-8, S-33), through the real filter chain. In these tests lead A is surveyed at X and links to a home, and lead B,
 * surveyed at X too, asks for a create. Needs Docker.
 */
class SurveyedPlaceApiPostgresTest extends LandlordApiTestBase {

	private static final String WARD_NAME = "Hải Châu";

	@Override
	String phonePrefix() {
		return "0374";
	}

	// ==================== homes and leads ====================

	/** A home of this account, stored at this address, with one unit; no intake made it. */
	private String homeAt(String address, TestUser owner) {
		String id = property(owner.userId(), WARD, WARD_NAME, address, "HOUSE", AddressNormalizer.normalize(address));
		ownership(id, owner.userId());
		unit(id, "U" + SEQUENCE.incrementAndGet(), "AVAILABLE");
		return id;
	}

	/** A house surveyed here, whose owner has confirmed and is checked. */
	private Passed checkedHouse(String address, TestUser owner) throws Exception {
		Passed passed = house(address);
		onAccountPath(() -> checked(passed, owner));
		return passed;
	}

	private Result link(Passed passed, String home) throws Exception {
		return linkTarget(passed.leadId(), home, passed.spaceIds(), List.of(unitOf(home)));
	}

	/** The lead links to this home and completes; where the places differ, a manager says first that they are one home. */
	private void linked(Passed passed, String home) throws Exception {
		Result chosen = link(passed, home);
		SurveyApiTestSupport.ok(chosen);
		if ("CASE_OPEN".equals(chosen.body().path("status").asString())) {
			ruled(caseOf(passed, "LINK_PLACE"), "SAME_ASSET", null);
		}
		available(passed.leadId(), passed.spaceIds(), "VACANT");
		completed(passed.leadId());
	}

	// ==================== cases ====================

	/** The latest case of this signal that names the lead's intake on either side. */
	private String caseOf(Passed passed, String signal) {
		String intake = intakeId(passed.leadId());
		return jdbc.queryForObject("select id from inventory_duplicate_cases where signal = ? and (intake_id = ? or"
				+ " candidate_intake_id = ?) order by created_at desc, id desc limit 1", String.class, signal, intake, intake);
	}

	private Result decide(TestUser caller, String caseId, String outcome, String proceedingOrNull) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("outcome", outcome);
		body.put("proceedingIntakeId", proceedingOrNull);
		body.put("basis", "Compared both files");
		body.put("expectedVersion", jdbc.queryForObject("select version from inventory_duplicate_cases where id = ?", Long.class,
				caseId));
		return api.post(caller, CASES + "/" + caseId + "/decision", body);
	}

	/** The manager rules on the case; the answer must be 200. */
	private void ruled(String caseId, String outcome, String proceedingOrNull) throws Exception {
		SurveyApiTestSupport.ok(decide(manager, caseId, outcome, proceedingOrNull));
	}

	private void assertCaseOpen(String signal, Passed passed) throws Exception {
		assertEquals("CASE_OPEN", blockOk(sale, passed.leadId()).path("status").asString());
		assertEquals("OPEN", jdbc.queryForObject("select status from inventory_duplicate_cases where id = ?", String.class,
				caseOf(passed, signal)));
	}

	private void assertForcedTo(String home, Passed passed) throws Exception {
		JsonNode block = blockOk(sale, passed.leadId());
		assertEquals("OWNER_CONFIRMED", block.path("status").asString(), block.toString());
		assertEquals(homeCode(home), block.path("forcedPropertyCode").asString(), block.toString());
	}

	// ==================== pins: what a ruling binds today (intake spec 4.7, 4.10) ====================

	/** Two leads of one owner surveyed at one place, and the ruling that both are one home, for which A goes on. */
	private record PairWon(Passed a, Passed b) {
	}

	/** @param homeOrNull a home that stands at the place already: its question to B is ruled DIFFERENT_ASSET first */
	private PairWon pairWon(String place, TestUser owner, String homeOrNull) throws Exception {
		Passed a = checkedHouse(place, owner);
		Passed b = checkedHouse(place, owner);
		assertEquals("CASE_OPEN", createTarget(b.leadId(), null).body().path("status").asString());
		if (homeOrNull != null) {
			ruled(caseOf(b, "ADDRESS"), "DIFFERENT_ASSET", null);
		}
		ruled(caseOf(b, "INTAKE"), "SAME_ASSET", intakeId(a.leadId()));
		return new PairWon(a, b);
	}

	/** The manager compared two leads and not the home, so a place that differs is still asked. */
	@Test
	void intakePairWon_linkFromElsewhere_linkPlaceAsked() throws Exception {
		TestUser owner = owner();
		String home = homeAt(unique("Pair Won Stored"), owner);
		PairWon pair = pairWon(unique("Pair Won Surveyed"), owner, null);
		linked(pair.a(), home);
		assertForcedTo(home, pair.b());

		SurveyApiTestSupport.ok(link(pair.b(), home));

		assertCaseOpen("LINK_PLACE", pair.b());
	}

	@Test
	void intakePairWon_linkPlaceRuledDifferent_linkStaysRefused() throws Exception {
		TestUser owner = owner();
		String home = homeAt(unique("Pair Place Stored"), owner);
		PairWon pair = pairWon(unique("Pair Place Surveyed"), owner, null);
		linked(pair.a(), home);
		SurveyApiTestSupport.ok(link(pair.b(), home));

		ruled(caseOf(pair.b(), "LINK_PLACE"), "DIFFERENT_ASSET", null);

		assertForcedTo(home, pair.b());
		assertRefused(400, "LINK_MAPPING_INVALID", link(pair.b(), home));
	}

	@Test
	void intakePairWon_homeRuledDifferent_linkStaysRefused() throws Exception {
		TestUser owner = owner();
		String place = unique("Pair Home Ruled");
		String home = homeAt(place, owner);
		PairWon pair = pairWon(place, owner, home);

		linked(pair.a(), home);

		assertForcedTo(home, pair.b());
		assertRefused(400, "LINK_MAPPING_INVALID", link(pair.b(), home));
	}

	@Test
	void sameAsset_thenAnotherLeadLinks_createStillRefused() throws Exception {
		TestUser owner = owner();
		String place = unique("Forced Then Linked");
		String home = homeAt(place, owner);
		Passed b = checkedHouse(place, owner);
		assertEquals("CASE_OPEN", createTarget(b.leadId(), null).body().path("status").asString());
		ruled(caseOf(b, "ADDRESS"), "SAME_ASSET", null);
		Passed other = checkedHouse(place, owner);

		linked(other, home);

		assertForcedTo(home, b);
		assertTrue(blockOk(sale, b.leadId()).path("target").isNull());
		assertRefused(409, "INTAKE_CREATE_NOT_ALLOWED", createTarget(b.leadId(), null));
	}
}
