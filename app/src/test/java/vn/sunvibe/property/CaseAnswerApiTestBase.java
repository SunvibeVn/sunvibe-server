package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.usecase.intake.InventoryIntakeReadinessUseCase;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeUseCase;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/** Homes of landlord records, intakes that meet them in a duplicate case, and what managers say about the two owners. */
abstract class CaseAnswerApiTestBase extends LandlordApiTestBase {

	static final String CASES = "/api/v1/staff/inventory-cases";
	static final String SAME = "SAME_PERSON";
	static final String OTHER = "OTHER_PERSON";

	@Autowired
	private InventoryIntakeReadinessUseCase readiness;

	@Autowired
	private UnitIntakeUseCase unitIntakes;

	// ==================== who owns what ====================

	/** A record's home, the result of a lead that was completed a day ago. */
	record Home(String propertyId, String record, String leadId) {

		OwnerRef owner() {
			return OwnerRef.party(record);
		}
	}

	Home homeOf(String record, String text) throws Exception {
		Passed passed = house(unique(text));
		onAccountPath(() -> createdHouse(passed, owner()));
		paperOwners().paperResult(passed.leadId(), record, Instant.now().minusSeconds(86_400));
		return new Home((String) intakeRow(passed.leadId()).get("result_property_id"), record, passed.leadId());
	}

	Home home(String text) throws Exception {
		return homeOf(paperOwners().record(recordPhone()), text);
	}

	/** Evidence of a record that has no home yet, accepted hours ago on the intake of this house. */
	Passed waiting(String text, String record, long secondsAgo) throws Exception {
		Passed passed = selectedHouse(text);
		paperOwners().accepted(intakeId(passed.leadId()), record, Instant.now().minusSeconds(secondsAgo));
		return passed;
	}

	/** A house that this account confirmed; a manager has checked it when {@code done}. */
	Passed ofAccount(String text, TestUser owner, boolean done) throws Exception {
		Passed passed = house(unique(text));
		onAccountPath(() -> done ? checked(passed, owner) : proved(passed, owner));
		return passed;
	}

	Home homeOfAccount(String text, TestUser owner) throws Exception {
		Passed passed = house(unique(text));
		onAccountPath(() -> createdHouse(passed, owner));
		return new Home((String) intakeRow(passed.leadId()).get("result_property_id"), null, passed.leadId());
	}

	String codeOf(String propertyId) {
		return jdbc.queryForObject("select property_code from properties where id = ?", String.class, propertyId);
	}

	Result link(Passed passed, String propertyId) throws Exception {
		return linkTarget(passed.leadId(), propertyId, passed.spaceIds(), List.of(unitOf(propertyId)));
	}

	/**
	 * The home stands where this intake was surveyed, as when an equal address opened their case, so the link asks nobody whether
	 * the two places are one. Then what a preview and a completion need.
	 */
	void readyToLinkThere(Passed passed, String propertyId) throws Exception {
		assertEquals(1, jdbc.update("update properties p set address_norm = i.address_norm, latitude = i.latitude,"
				+ " longitude = i.longitude from inventory_intakes i where i.id = ? and p.id = ?", intakeId(passed.leadId()), propertyId));
		readyToLink(passed, propertyId);
	}

	void assertWaits(String leadId) throws Exception {
		JsonNode block = blockOk(sale, leadId);
		assertEquals("CASE_OPEN", block.path("status").asString(), block.toString());
		assertEquals("WAITING", block.path("caseState").asString(), block.toString());
	}

	void assertForcedTo(String leadId, String propertyId) throws Exception {
		JsonNode block = blockOk(sale, leadId);
		assertEquals("OWNER_CONFIRMED", block.path("status").asString(), block.toString());
		assertEquals(codeOf(propertyId), block.path("forcedPropertyCode").asString(), block.toString());
	}

	/** Every lead whose completed result is the home of this one: the set read names each of them on a unit. */
	private String[] leadsOfTheHomeOf(String leadId) {
		return jdbc.queryForList("select distinct lead_id from inventory_intakes where status = 'COMPLETED' and result_property_id in"
				+ " (select result_property_id from inventory_intakes where lead_id = ? and status = 'COMPLETED')", String.class, leadId)
				.toArray(String[]::new);
	}

	/** The result of this lead is usable and its units carry exactly these reasons, read alone and in the set read. */
	void assertUnitReasons(String leadId, String reasons) throws Exception {
		JsonNode read = blockOk(leader, leadId).path("readiness");
		assertEquals("USABLE", read.path("state").asString(), read.toString());
		assertEquals(1, read.path("units").size(), read.toString());
		assertEquals(reasons, read.path("units").path(0).path("reasons").toString(), read.toString());
		assertSetReadAgrees(leadId);
	}

	/** The set read of units and the read of one lead answer the same for every lead with a result on this lead's home. */
	void assertSetReadAgrees(String leadId) {
		new UnitIntakeParity(unitIntakes, readiness, jdbc).check(leadsOfTheHomeOf(leadId));
	}

	void assertNotDisputed(String leadId) throws Exception {
		assertUnitReasons(leadId, "[]");
	}

	void assertDisputed(String leadId) throws Exception {
		assertUnitReasons(leadId, "[\"PROPERTY_STOP\"]");
	}

	// ==================== an open case ====================

	/** An intake with accepted evidence of a record, and an open case that asks whether its house is this home. */
	record Asked(Passed waiting, String record, Home home, String caseId) {

		String leadId() {
			return waiting.leadId();
		}
	}

	Asked asked(String text) throws Exception {
		return askedAbout(text, home(text + " Home"));
	}

	Asked askedAbout(String text, Home home) throws Exception {
		String record = paperOwners().record(recordPhone());
		Passed waiting = waiting(text, record, 7200);
		return new Asked(waiting, record, home, openCase(waiting.leadId(), home));
	}

	String openCase(String leadId, Home home) {
		return paperOwners().caseOpen(intakeId(leadId), home.propertyId(), "ADDRESS");
	}

	/** Two open intakes and the case that asks whether they are one home, with the evidence of both sides. */
	record Pair(Passed waiting, Passed winner, String waitingProof, String winnerProof, String winnerRecord, String caseId) {
	}

	Pair pair(String text) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String winnerRecord = paper.record(recordPhone());
		Passed winner = waiting(text + " Winner", winnerRecord, 14_400);
		Passed waiting = waiting(text, paper.record(recordPhone()), 7200);
		return new Pair(waiting, winner, proofInForce(waiting.leadId()), proofInForce(winner.leadId()), winnerRecord,
				paper.pairOpen(intakeId(waiting.leadId()), intakeId(winner.leadId())));
	}

	Pair decidedPair(String text, String answer) throws Exception {
		Pair pair = pair(text);
		SurveyApiTestSupport.ok(decide(manager, pair.caseId(), decision(pair.caseId(), "SAME_ASSET", intakeId(pair.winner().leadId()),
				answer)));
		return pair;
	}

	Map<String, Object> caseRow(String caseId) {
		return jdbc.queryForMap("select * from inventory_duplicate_cases where id = ?", caseId);
	}

	List<Map<String, Object>> answersOf(String caseId) {
		return jdbc.queryForList("select * from inventory_case_owner_answers where case_id = ? order by answered_at, id", caseId);
	}

	/** The body of a decision, with the version of the case as it is now. */
	Map<String, Object> decision(String caseId, String outcome, String proceedingOrNull, String answerOrNull) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("outcome", outcome);
		body.put("proceedingIntakeId", proceedingOrNull);
		body.put("basis", "Compared both files");
		body.put("ownerAnswer", answerOrNull);
		body.put("expectedVersion", caseRow(caseId).get("version"));
		return body;
	}

	Result decide(TestUser caller, String caseId, Map<String, Object> body) throws Exception {
		return api.post(caller, CASES + "/" + caseId + "/decision", body);
	}

	/** The manager rules that the intake is the home the case names. */
	Result decideSame(String caseId, String answerOrNull) throws Exception {
		return decide(manager, caseId, decision(caseId, "SAME_ASSET", null, answerOrNull));
	}

	/** The evidence in force of this lead, accepted a minute ago for this record. */
	String acceptedNow(String leadId, String record) {
		return paperOwners().accepted(intakeId(leadId), record, Instant.now().minusSeconds(60));
	}

	/** The manager rules that the intake is the home the case names, and gives this answer; it must be 200. */
	void ruledSame(String caseId, String answer) throws Exception {
		SurveyApiTestSupport.ok(decideSame(caseId, answer));
	}

	/** Everything a decision could change: the case, its answers, and the intakes and evidence of both sides. */
	List<Object> storedOfCase(String caseId) {
		Map<String, Object> row = caseRow(caseId);
		List<Object> stored = new ArrayList<>(List.of(row, answersOf(caseId)));
		for (String side : List.of("intake_id", "candidate_intake_id")) {
			stored.add(jdbc.queryForList("select * from inventory_intakes where id = ?", row.get(side)));
			stored.add(jdbc.queryForList("select * from inventory_owner_proofs where intake_id = ? order by id", row.get(side)));
		}
		return stored;
	}

	/** This decision is refused with the code at these fields, and nothing of it is stored. */
	Result assertDecisionRefused(int status, String code, TestUser caller, String caseId, Map<String, Object> body, String... fields)
			throws Exception {
		return assertCaseUnchanged(status, code, caseId, () -> decide(caller, caseId, body), fields);
	}

	private Result assertCaseUnchanged(int status, String code, String caseId, Callable<Result> command, String... fields)
			throws Exception {
		List<Object> before = storedOfCase(caseId);

		Result answer = command.call();

		assertRefused(status, code, answer);
		assertEquals(List.of(fields), fieldsOf(answer), answer.rawBody());
		assertEquals(before, storedOfCase(caseId));
		return answer;
	}

	// ==================== an answer on a decided case ====================

	/** The body of an answer about this evidence of the waiting intake, with the version of the case as it is now. */
	Map<String, Object> ownerAnswer(String caseId, String proofId, String otherProofIdOrNull, String answer) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("proofId", proofId);
		body.put("otherProofId", otherProofIdOrNull);
		body.put("answer", answer);
		body.put("basis", "Called both landlords");
		body.put("expectedVersion", caseRow(caseId).get("version"));
		return body;
	}

	Result answer(TestUser caller, String caseId, Map<String, Object> body) throws Exception {
		return api.post(caller, CASES + "/" + caseId + "/owner-answers", body);
	}

	/** This manager answers about this evidence and the owner of the home the case names; the answer must be 200. */
	void answered(TestUser caller, String caseId, String proofId, String answer) throws Exception {
		answered(caller, caseId, proofId, null, answer);
	}

	void answered(TestUser caller, String caseId, String proofId, String otherProofIdOrNull, String answer) throws Exception {
		SurveyApiTestSupport.ok(answer(caller, caseId, ownerAnswer(caseId, proofId, otherProofIdOrNull, answer)));
	}

	/** This answer is refused with the code at these fields, and nothing of it is stored. */
	Result assertAnswerRefused(int status, String code, TestUser caller, String caseId, Map<String, Object> body, String... fields)
			throws Exception {
		return assertCaseUnchanged(status, code, caseId, () -> answer(caller, caseId, body), fields);
	}

	Map<String, Object> proofRow(String proofId) {
		return jdbc.queryForMap("select * from inventory_owner_proofs where id = ?", proofId);
	}

	void createdBy(String record, TestUser user) {
		jdbc.update("update landlord_parties set created_by_user_id = ? where id = ?", user.userId(), record);
	}

	static List<String> fieldsOf(Result answer) {
		List<String> named = new ArrayList<>();
		answer.body().path("errors").forEach(error -> named.add(error.path("field").asString()));
		return named;
	}

	static Instant time(Object stored) {
		return ((Timestamp) stored).toInstant();
	}
}
