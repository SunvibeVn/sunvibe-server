package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.hibernate.Session;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.brokerage.core.application.usecase.EligibilityQueryUseCase;
import vn.sunvibe.brokerage.core.application.usecase.StaffViewer;
import vn.sunvibe.property.core.application.service.intake.IntakeEvaluator;
import vn.sunvibe.property.core.application.service.intake.IntakeState;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeViewer;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.IntakeReadUseCase;
import vn.sunvibe.property.core.application.usecase.intake.LandlordWithdrawalReadUseCase;
import vn.sunvibe.property.core.application.usecase.intake.OwnerCheckUseCase;
import vn.sunvibe.property.core.application.usecase.intake.OwnerConfirmationUseCase;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContext;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContextUseCase;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeUseCase;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.policy.intake.AddressNormalizer;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * What the duplicate cases of an intake make of its block, of the two check contexts and of the other reads of the lead
 * (property-create intake spec 4.10, paper-owner spec 4.10), what the cases of its home make of its readiness, and that each
 * read costs the same statements for few cases and for many. Needs Docker.
 */
@Import(StatementCounter.Config.class)
class IntakeCaseFactsApiPostgresTest extends CaseAnswerApiTestBase {

	private static final String CONTEXT_READ = "OWNER_CHECK_CONTEXT";
	private static final String NO_CASE = "NO_CASE";

	@Autowired
	private IntakeReadUseCase blocks;

	@Autowired
	private OwnerCheckUseCase ownerChecks;

	@Autowired
	private PaperCheckContextUseCase checkContexts;

	@Autowired
	private LandlordWithdrawalReadUseCase withdrawalReads;

	@Autowired
	private OwnerConfirmationUseCase confirmations;

	@Autowired
	private EligibilityQueryUseCase eligibilities;

	@Autowired
	private UnitIntakeUseCase unitIntakes;

	@Autowired
	private IntakeEvaluator evaluator;

	@Autowired
	private IntakeLeadPort leads;

	@PersistenceContext
	private EntityManager entityManager;

	@Autowired
	private StatementCounter counter;

	/** What the block says of the cases of an intake. */
	private record Shown(String status, String caseState, String forcedCodeOrNull) {
	}

	/** An intake, by the name of what stands around it. */
	private record Situation(String leadId, Shown shown) {
	}

	/** The intakes whose landlord is a record, and those whose owner is an account; each built once, on first use. */
	private final Map<String, Situation> ofRecords = new LinkedHashMap<>();
	private final Map<String, Situation> ofAccounts = new LinkedHashMap<>();

	@Override
	String phonePrefix() {
		return "0996";
	}

	// ==================== the intakes ====================

	private static Shown confirmed(String caseState) {
		return new Shown("OWNER_CONFIRMED", caseState, null);
	}

	private Shown forcedTo(String propertyId) {
		return new Shown("OWNER_CONFIRMED", "DECIDED", codeOf(propertyId));
	}

	private static Shown waits() {
		return new Shown("CASE_OPEN", "WAITING", null);
	}

	/** A home from before there were intakes, which an account owns. */
	private String earlierHome(TestUser owner) {
		String street = unique("Facts Earlier Home");
		String id = property(owner.userId(), "20194", "Hải Châu", street, "HOUSE", AddressNormalizer.normalize(street));
		ownership(id, owner.userId());
		return id;
	}

	private Passed ofRecord(String text, String record) throws Exception {
		return waiting("Facts " + text, record, 7200);
	}

	private Passed ofRecord(String text) throws Exception {
		return ofRecord(text, paperOwners().record(recordPhone()));
	}

	private String open(Passed passed, String propertyId) {
		return paperOwners().caseOpen(intakeId(passed.leadId()), propertyId, "ADDRESS");
	}

	private String decided(Passed passed, String propertyId) {
		return paperOwners().caseDecided(intakeId(passed.leadId()), propertyId);
	}

	private void different(Passed passed, String propertyId) {
		assertEquals(1, jdbc.update("update inventory_duplicate_cases set status = 'DECIDED', outcome = 'DIFFERENT_ASSET',"
				+ " basis = 'Two houses', decided_by_user_id = ?, decided_at = ? where id = ?", manager.userId(),
				Timestamp.from(Instant.now()), open(passed, propertyId)));
	}

	/** A decision about a selection that this intake does not have now. */
	private void ofAnotherSelection(Passed passed, String propertyId) {
		assertEquals(1, jdbc.update("update inventory_duplicate_cases set scope_hash = ?, status = 'DECIDED',"
				+ " outcome = 'SAME_ASSET', decided_at = ? where id = ?", "0".repeat(64), Timestamp.from(Instant.now()),
				open(passed, propertyId)));
	}

	/** An open case with an intake whose lead is closed by now. */
	private void withDeadSide(Passed passed) throws Exception {
		Passed dead = ofRecord("Dead Side");
		paperOwners().pairOpen(intakeId(passed.leadId()), intakeId(dead.leadId()));
		close(dead.leadId());
	}

	/** An intake whose owner has lost a sign-in since they confirmed it. */
	private Passed signedOut(String text) throws Exception {
		TestUser owner = owner();
		Passed passed = ofAccount(text, owner, true);
		assertEquals(1, jdbc.update("update users set sign_in_losses = sign_in_losses + 1 where id = ?", owner.userId()));
		return passed;
	}

	private void answered(String caseId, String proofId, OwnerRef other, String... answers) {
		for (String answer : answers) {
			paperOwners().answered(caseId, proofId, other, answer);
		}
	}

	/**
	 * Decided to be this home while the evidence named somebody else, about whom these answers were given; the evidence names the
	 * landlord of the home by now. Answers the evidence from before.
	 */
	private String answeredOnTheWayTo(Home home, Passed passed, String... answers) {
		String before = proofInForce(passed.leadId());
		answered(decided(passed, home.propertyId()), before, home.owner(), answers);
		acceptedNow(passed.leadId(), home.record());
		return before;
	}

	/** The evidence names the landlord of the one home, and "same person" was said of the landlord of the other one. */
	private void tiedToTheFirst(Passed passed, Home first, Home second) {
		decided(passed, first.propertyId());
		answered(decided(passed, second.propertyId()), proofInForce(passed.leadId()), second.owner(), SAME);
	}

	private void ofRecords(String name, Passed passed, Shown shown) {
		ofRecords.put(name, new Situation(passed.leadId(), shown));
	}

	private void ofAccounts(String name, Passed passed, Shown shown) {
		ofAccounts.put(name, new Situation(passed.leadId(), shown));
	}

	private void arrangeRecords() throws Exception {
		if (!ofRecords.isEmpty()) {
			return;
		}
		PaperOwnerFixture paper = paperOwners();
		Home home = home("Facts Home");
		String earlier = earlierHome(owner());
		String record = paper.record(recordPhone());
		Home own = homeOf(record, "Facts Own Home");
		ofRecords(NO_CASE, ofRecord("No Case"), confirmed("NONE"));

		Passed openHome = ofRecord("Open Home");
		open(openHome, home.propertyId());
		ofRecords("OPEN_HOME", openHome, confirmed("OPEN"));
		Passed openEarlier = ofRecord("Open Earlier");
		open(openEarlier, earlier);
		ofRecords("OPEN_HOME_WITHOUT_INTAKE", openEarlier, confirmed("OPEN"));
		Pair pair = pair("Facts Open Pair");
		ofRecords("OPEN_PAIR", pair.waiting(), confirmed("OPEN"));
		ofRecords("OPEN_PAIR_OTHER_SIDE", pair.winner(), confirmed("OPEN"));
		Passed besideDead = ofRecord("Beside Dead");
		withDeadSide(besideDead);
		ofRecords("OPEN_DEAD_SIDE", besideDead, confirmed("NONE"));
		// The other record is in use again, so only its count tells that its evidence is over
		Pair stopped = pair("Facts Stopped");
		paper.stopAll(stopped.winnerRecord());
		paper.active(stopped.winnerRecord());
		ofRecords("OPEN_OTHER_SIDE_STOPPED", stopped.waiting(), confirmed("NONE"));
		Pair photoLost = pair("Facts Photo Lost");
		assertEquals(1, jdbc.update("update survey_media set content_missing_at = ? where id = ?", Timestamp.from(Instant.now()),
				photoLost.winner().photoIds().getFirst()));
		ofRecords("OPEN_OTHER_SIDE_PHOTO_LOST", photoLost.waiting(), confirmed("NONE"));
		Pair takenBack = pair("Facts Taken Back");
		fixture.requalify(leader, takenBack.winner().checklistId(), "OTHER");
		ofRecords("OPEN_OTHER_SIDE_TAKEN_BACK", takenBack.waiting(), confirmed("NONE"));
		Passed selection = ofRecord("Other Selection");
		ofAnotherSelection(selection, home.propertyId());
		ofRecords("OTHER_SELECTION", selection, confirmed("NONE"));

		Passed different = ofRecord("Different");
		different(different, home.propertyId());
		ofRecords("DIFFERENT", different, confirmed("DECIDED"));
		Passed others = ofRecord("Others Home");
		decided(others, home.propertyId());
		ofRecords("OTHERS_HOME", others, waits());
		Passed othersEarlier = ofRecord("Others Earlier");
		decided(othersEarlier, earlier);
		ofRecords("OTHERS_HOME_WITHOUT_INTAKE", othersEarlier, waits());
		Passed ownHome = ofRecord("Own", record);
		decided(ownHome, own.propertyId());
		ofRecords("OWN_HOME", ownHome, forcedTo(own.propertyId()));
		Passed ownResult = ofRecord("Own Result", record);
		paper.pairDecided(intakeId(ownResult.leadId()), intakeId(own.leadId()));
		ofRecords("OWN_COMPLETED_SIDE", ownResult, forcedTo(own.propertyId()));
		Passed loser = ofRecord("Loser");
		Passed winner = ofRecord("Winner");
		paper.pairDecided(intakeId(loser.leadId()), intakeId(winner.leadId()));
		ofRecords("OPEN_WINNER", loser, waits());
		ofRecords("OPEN_WINNER_OTHER_SIDE", winner, confirmed("DECIDED"));
		Passed notChecked = ofRecord("Winner Gone Not Checked");
		waitedBehindOneThatIsGone(ofRecord("Winner Gone"), notChecked.leadId());
		ofRecords("WINNER_GONE_NOT_CHECKED_SINCE", notChecked, waits());
		String stoppedRecord = paper.record(recordPhone());
		Passed killed = ofRecord("Winner Gone Killed", stoppedRecord);
		waitedBehindOneThatIsGone(ofRecord("Winner Gone Too"), killed.leadId());
		paper.stopAll(stoppedRecord);
		paper.active(stoppedRecord);
		ofRecords("WINNER_GONE_EVIDENCE_KILLED", killed, new Shown("DRAFT", "NONE", null));

		Passed otherPerson = ofRecord("Other Person");
		answeredOnTheWayTo(home, otherPerson, OTHER);
		ofRecords("OTHER_PERSON", otherPerson, waits());
		Passed cancelled = ofRecord("Cancelled");
		paper.cancel(answeredOnTheWayTo(home, cancelled, OTHER), Instant.now());
		ofRecords("OTHER_PERSON_OF_CANCELLED", cancelled, forcedTo(home.propertyId()));
		Passed toSame = ofRecord("Replaced By Same");
		answeredOnTheWayTo(home, toSame, OTHER, SAME);
		ofRecords("REPLACED_BY_SAME", toSame, forcedTo(home.propertyId()));
		Passed toOther = ofRecord("Replaced By Other");
		answeredOnTheWayTo(home, toOther, SAME, OTHER);
		ofRecords("REPLACED_BY_OTHER", toOther, waits());

		Passed tied = ofRecord("Tied", record);
		tiedToTheFirst(tied, own, home);
		ofRecords("TIED_TO_OWN_HOME", tied, forcedTo(own.propertyId()));
		// No answer can lead a lead with a result, so its second case goes on holding it
		Passed before = house(unique("Facts Result"));
		completedOnPaper(before, "Lê Thị Hồ Sơ", recordPhone());
		Passed after = newSurvey(before, "Facts After Result");
		selected(after.leadId(), after.spaceIds());
		acceptedNow(after.leadId(), record);
		tiedToTheFirst(after, own, home);
		ofRecords("TIED_BESIDE_RESULT", after, new Shown("CASE_OPEN", "WAITING", codeOf(own.propertyId())));

		Passed released = ofRecord("Many Released");
		answeredOnTheWayTo(home, released, OTHER, SAME);
		answered(decided(released, own.propertyId()), proofInForce(released.leadId()), own.owner(), SAME);
		different(released, earlier);
		ofAnotherSelection(released, own.propertyId());
		withDeadSide(released);
		ofRecords("MANY_RELEASED", released, forcedTo(home.propertyId()));
		Passed many = ofRecord("Many");
		answeredOnTheWayTo(home, many, OTHER, SAME);
		open(many, own.propertyId());
		open(many, earlier);
		withDeadSide(many);
		paper.pairDecided(intakeId(many.leadId()), intakeId(ofRecord("Many Winner").leadId()));
		ofRecords("MANY", many, new Shown("CASE_OPEN", "OPEN", codeOf(home.propertyId())));
	}

	private void arrangeAccounts() throws Exception {
		if (!ofAccounts.isEmpty()) {
			return;
		}
		Home home = home("Facts Account Beside Record");
		String earlier = earlierHome(owner());
		ofAccounts(NO_CASE, ofAccount("Facts Account No Case", owner(), true), confirmed("NONE"));
		ofAccounts("NO_CASE_UNCHECKED", ofAccount("Facts Account Unchecked", owner(), false), confirmed("NONE"));
		Passed openHome = ofAccount("Facts Account Open", owner(), false);
		open(openHome, home.propertyId());
		ofAccounts("OPEN_HOME", openHome, confirmed("OPEN"));
		Passed openEarlier = ofAccount("Facts Account Open Earlier", owner(), true);
		open(openEarlier, earlier);
		ofAccounts("OPEN_HOME_WITHOUT_INTAKE", openEarlier, confirmed("OPEN"));
		Passed one = ofAccount("Facts Account One", owner(), false);
		Passed another = ofAccount("Facts Account Another", owner(), true);
		paperOwners().pairOpen(intakeId(one.leadId()), intakeId(another.leadId()));
		ofAccounts("OPEN_PAIR", one, confirmed("OPEN"));
		ofAccounts("OPEN_PAIR_OTHER_SIDE", another, confirmed("OPEN"));
		Passed besideDead = ofAccount("Facts Account Beside Dead", owner(), true);
		withDeadSide(besideDead);
		ofAccounts("OPEN_DEAD_SIDE", besideDead, confirmed("NONE"));
		Passed besideSignedOut = ofAccount("Facts Account Beside Signed Out", owner(), true);
		paperOwners().pairOpen(intakeId(besideSignedOut.leadId()), intakeId(signedOut("Facts Account Signed Out").leadId()));
		ofAccounts("OPEN_OTHER_SIDE_SIGNED_OUT", besideSignedOut, confirmed("NONE"));

		Passed different = ofAccount("Facts Account Different", owner(), true);
		different(different, home.propertyId());
		ofAccounts("DIFFERENT", different, confirmed("DECIDED"));
		Passed others = ofAccount("Facts Account Others", owner(), true);
		decided(others, home.propertyId());
		ofAccounts("OTHERS_HOME", others, waits());
		Passed answered = ofAccount("Facts Account Answered", owner(), true);
		answered(decided(answered, home.propertyId()), proofInForce(answered.leadId()), home.owner(), SAME, OTHER);
		ofAccounts("ANSWER_REPLACED", answered, waits());
		TestUser owner = owner();
		String own = earlierHome(owner);
		Passed ownHome = ofAccount("Facts Account Own", owner, true);
		decided(ownHome, own);
		ofAccounts("OWN_HOME_WITHOUT_INTAKE", ownHome, forcedTo(own));
		TestUser unchecked = owner();
		Passed notYet = ofAccount("Facts Account Own Unchecked", unchecked, false);
		decided(notYet, earlierHome(unchecked));
		ofAccounts("OWN_HOME_UNCHECKED", notYet, confirmed("DECIDED"));

		TestUser ofMany = owner();
		String ownOfMany = earlierHome(ofMany);
		Passed many = ofAccount("Facts Account Many", ofMany, true);
		decided(many, ownOfMany);
		answered(decided(many, home.propertyId()), proofInForce(many.leadId()), home.owner(), OTHER, SAME);
		open(many, earlier);
		different(many, home("Facts Account Different Home").propertyId());
		withDeadSide(many);
		ofAccounts("MANY", many, new Shown("CASE_OPEN", "OPEN", codeOf(ownOfMany)));
	}

	// ==================== what is shown ====================

	private Shown shown(TestUser reader, String leadId) throws Exception {
		JsonNode block = blockOk(reader, leadId);
		JsonNode forced = block.path("forcedPropertyCode");
		return new Shown(block.path("status").asString(), block.path("caseState").asString(),
				forced.isNull() ? null : forced.asString());
	}

	/** The assignee and a checker read the same of the cases. */
	private void assertBlocks(Map<String, Situation> situations) throws Exception {
		Map<String, Shown> expected = new LinkedHashMap<>();
		situations.forEach((name, situation) -> expected.put(name, situation.shown()));
		for (TestUser reader : List.of(sale, manager)) {
			Map<String, Shown> found = new LinkedHashMap<>();
			for (Map.Entry<String, Situation> situation : situations.entrySet()) {
				found.put(situation.getKey(), shown(reader, situation.getValue().leadId()));
			}
			assertEquals(lines(expected), lines(found));
		}
	}

	private static String lines(Map<String, ?> values) {
		List<String> lines = new ArrayList<>();
		values.forEach((name, value) -> lines.add(name + " " + value));
		return String.join("\n", lines);
	}

	@Test
	void block_casesOfARecord_eachSituation() throws Exception {
		arrangeRecords();

		assertBlocks(ofRecords);
	}

	@Test
	void block_casesOfAnAccount_eachSituation() throws Exception {
		arrangeAccounts();

		assertBlocks(ofAccounts);
	}

	/**
	 * Whatever the cases say, a checker reads about the account of the evidence in force; the assignee, and a checker who worked
	 * on the lead, read nothing.
	 */
	@Test
	void ownerCheckContext_eachSituation_theAccountOfTheEvidence() throws Exception {
		arrangeAccounts();
		TestUser worker = staff("Facts Worker", "SALES_MANAGER");
		Map<String, List<Object>> expected = new LinkedHashMap<>();
		Map<String, List<Object>> found = new LinkedHashMap<>();
		for (Map.Entry<String, Situation> situation : ofAccounts.entrySet()) {
			String leadId = situation.getValue().leadId();
			int read = accessRows(leadId, CONTEXT_READ);
			String proofId = proofInForce(leadId);
			Object basis = proofRow(proofId).get("owner_check_basis");
			expected.put(situation.getKey(), List.of(proofId, String.valueOf(basis), "{\"accountProofs\":1,\"accountRefusals\":0,"
					+ "\"creatorProofs\":1,\"creatorRefusals\":0,\"otherOpenLeadsOfPhone\":0,\"otherOwnersOnPhone\":0}", "[]", read + 1));

			workedOn(leadId, worker);
			assertRefused(403, "FORBIDDEN", context(sale, leadId));
			assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", context(worker, leadId));
			Result answer = context(manager, leadId);

			SurveyApiTestSupport.ok(answer);
			JsonNode body = answer.body();
			found.put(situation.getKey(), List.of(body.path("proofId").asString(),
					body.path("basis").isNull() ? "null" : body.path("basis").asString(), body.path("signals").toString(),
					body.path("refusals").toString(), accessRows(leadId, CONTEXT_READ)));
		}

		assertEquals(lines(expected), lines(found));
	}

	@Test
	void ownerCheckContext_signInLostSince_nothingShown() throws Exception {
		Passed passed = signedOut("Facts Context Signed Out");
		open(passed, earlierHome(owner()));

		assertRefused(409, "INTAKE_STATE", context(manager, passed.leadId()));

		assertEquals(0, accessRows(passed.leadId(), CONTEXT_READ));
	}

	// ==================== the reads beside the block ====================

	/** The situations in which "same person" was said of two records and leads the intake to the record its evidence names. */
	private static final Set<String> BOUND = Set.of("REPLACED_BY_SAME", "MANY_RELEASED", "MANY");

	/** The situation whose landlord stopped everything after the evidence was accepted. */
	private static final Set<String> STOPPED_LANDLORD = Set.of("WINNER_GONE_EVIDENCE_KILLED");

	/** The situations whose evidence names a landlord with a home. */
	private static final Set<String> LANDLORD_WITH_A_HOME = Set.of("OWN_HOME", "OWN_COMPLETED_SIDE", "OTHER_PERSON",
			"OTHER_PERSON_OF_CANCELLED", "REPLACED_BY_SAME", "REPLACED_BY_OTHER", "TIED_TO_OWN_HOME", "TIED_BESIDE_RESULT",
			"MANY_RELEASED", "MANY");

	/** Of all that the cases say, a checker of evidence on paper reads whether an answer binds it; each read is logged once. */
	@Test
	void paperCheckContext_eachSituation_theEvidenceAndItsAnswer() throws Exception {
		arrangeRecords();
		Map<String, List<Object>> expected = new LinkedHashMap<>();
		Map<String, List<Object>> found = new LinkedHashMap<>();
		for (Map.Entry<String, Situation> situation : ofRecords.entrySet()) {
			String leadId = situation.getValue().leadId();
			int read = accessRows(leadId, "PAPER_CHECK_READ");
			expected.put(situation.getKey(), List.of(proofInForce(leadId), true, true, true,
					STOPPED_LANDLORD.contains(situation.getKey()), BOUND.contains(situation.getKey()), read + 1));

			JsonNode body = checkContextOk(manager, leadId);

			found.put(situation.getKey(), List.of(body.path("proofId").asString(), body.path("accepted").asBoolean(),
					body.path("onCurrentIntake").asBoolean(), body.path("gateReady").asBoolean(), body.path("stopped").asBoolean(),
					body.path("boundByAnswer").asBoolean(), accessRows(leadId, "PAPER_CHECK_READ")));
		}

		assertEquals(lines(expected), lines(found));
	}

	/** What a withdrawal needs is the same whatever the cases say; the assignee reads nothing of the landlord. */
	@Test
	void withdrawals_eachSituation_theEvidenceAndItsLandlord() throws Exception {
		arrangeRecords();
		Map<String, List<Object>> expected = new LinkedHashMap<>();
		Map<String, List<Object>> found = new LinkedHashMap<>();
		for (Map.Entry<String, Situation> situation : ofRecords.entrySet()) {
			String leadId = situation.getValue().leadId();
			long version = ((Number) intakeRow(leadId).get("version")).longValue();
			expected.put(situation.getKey(), List.of("[\"PROPERTY\",\"LANDLORD\"]", version, proofInForce(leadId),
					LANDLORD_WITH_A_HOME.contains(situation.getKey()) ? 1 : 0, 0, "[\"PROPERTY\"]", version, true));

			JsonNode body = withdrawalsOk(manager, leadId);
			JsonNode ofAssignee = withdrawalsOk(sale, leadId);

			found.put(situation.getKey(), List.of(body.path("scopes").toString(), body.path("version").asLong(),
					body.path("landlord").path("proofId").asString(), body.path("landlord").path("affectedProperties").asInt(),
					body.path("withdrawals").path("total").asInt(), ofAssignee.path("scopes").toString(),
					ofAssignee.path("version").asLong(), ofAssignee.path("landlord").isNull()));
		}

		assertEquals(lines(expected), lines(found));
	}

	/** An owner reads what the request says while its survey stands, whatever cases there are, and nothing after that. */
	@Test
	void requestDetails_besideCases_whatTheRequestSays() throws Exception {
		Requested requested = requested("Facts Request Details");
		Result before = details(requested);
		SurveyApiTestSupport.ok(before);
		assertEquals("HOUSE", before.body().path("assetType").asString());
		assertTrue(before.body().path("address").asString().contains("Facts Request Details"), before.rawBody());

		besideCases(requested, others(1), 1);

		assertEquals(before.body(), details(requested).body());
		fixture.requalify(leader, requested.passed().checklistId(), "OTHER");
		Result after = details(requested);
		assertEquals(400, after.status(), after.rawBody());
		assertEquals("CONFIRMATION_INVALID", after.body().path("code").asString());
	}

	private Result details(Requested requested) throws Exception {
		return details(requested.account(), requested.issued().requestId(), requested.issued().code());
	}

	/** Another intake was found to be this home while its evidence named somebody else, of whom these answers were given. */
	private Home answeredAbout(String text, String... answers) throws Exception {
		Home home = home(text);
		Passed other = ofRecord(text + " Other");
		answered(decided(other, home.propertyId()), proofInForce(other.leadId()), home.owner(), answers);
		return home;
	}

	/** The same as a case with the intake that the home came from, which won it. */
	private Home wonAgainst(String text, String... answers) throws Exception {
		Home home = home(text);
		Passed other = ofRecord(text + " Other");
		answered(paperOwners().pairDecided(intakeId(other.leadId()), intakeId(home.leadId())), proofInForce(other.leadId()),
				home.owner(), answers);
		return home;
	}

	/**
	 * Another lead with a result on the home was surveyed again, and that later intake was ruled to be another home. The survey
	 * that its result stood on was taken back for it, which stops the unit as well.
	 */
	private String resultRuledOut() throws Exception {
		TwoLeads two = twoLeadsOneHome("Facts Ruled Out", Instant.now().minusSeconds(86_400));
		Passed later = newSurvey(two.second(), "Facts Ruled Out Later");
		selected(later.leadId(), later.spaceIds());
		different(later, two.home());
		return two.first().leadId();
	}

	/** The lead of a landlord's home, and the stops of its one unit. */
	private record Named(String leadId, List<String> stops) {
	}

	private static Named notStopped(String leadId) {
		return new Named(leadId, List.of());
	}

	private static Named homeStopped(String leadId) {
		return new Named(leadId, List.of("PROPERTY"));
	}

	/** The homes by what the cases that name them say. */
	private Map<String, Named> homesOfCases() throws Exception {
		Map<String, Named> homes = new LinkedHashMap<>();
		homes.put("NO_CASE", notStopped(home("Facts Named No Case").leadId()));
		Home openCase = home("Facts Named Open");
		open(ofRecord("Named Open Other"), openCase.propertyId());
		homes.put("OPEN", notStopped(openCase.leadId()));
		Home different = home("Facts Named Different");
		different(ofRecord("Named Different Other"), different.propertyId());
		homes.put("DIFFERENT", notStopped(different.leadId()));
		Home sameLandlord = home("Facts Named Same Landlord");
		decided(ofRecord("Named Same Landlord Other", sameLandlord.record()), sameLandlord.propertyId());
		homes.put("SAME_LANDLORD", notStopped(sameLandlord.leadId()));
		homes.put("NOT_ANSWERED", homeStopped(answeredAbout("Facts Named Not Answered").leadId()));
		homes.put("SAME_PERSON", notStopped(answeredAbout("Facts Named Same Person", SAME).leadId()));
		homes.put("OTHER_PERSON", homeStopped(answeredAbout("Facts Named Other Person", OTHER).leadId()));
		homes.put("REPLACED_BY_SAME", notStopped(answeredAbout("Facts Named To Same", OTHER, SAME).leadId()));
		homes.put("REPLACED_BY_OTHER", homeStopped(answeredAbout("Facts Named To Other", SAME, OTHER).leadId()));
		homes.put("WON_SAME_PERSON", notStopped(wonAgainst("Facts Won Same Person", SAME).leadId()));
		homes.put("WON_OTHER_PERSON", homeStopped(wonAgainst("Facts Won Other Person", OTHER).leadId()));
		Home ofAnAccount = home("Facts Named Account");
		decided(ofAccount("Facts Named Account Other", owner(), true), ofAnAccount.propertyId());
		homes.put("ACCOUNT", homeStopped(ofAnAccount.leadId()));
		Home abandoned = home("Facts Named Abandoned");
		Passed gone = ofRecord("Named Abandoned Other");
		answered(decided(gone, abandoned.propertyId()), proofInForce(gone.leadId()), abandoned.owner(), OTHER);
		assertEquals(1, jdbc.update("update inventory_intakes set status = 'ABANDONED' where id = ?", intakeId(gone.leadId())));
		homes.put("OTHER_PERSON_OF_ABANDONED", homeStopped(abandoned.leadId()));
		Home many = answeredAbout("Facts Named Many", SAME);
		open(ofRecord("Named Many Open"), many.propertyId());
		different(ofRecord("Named Many Different"), many.propertyId());
		Passed last = ofRecord("Named Many Last");
		answered(decided(last, many.propertyId()), proofInForce(last.leadId()), many.owner(), OTHER);
		homes.put("MANY", homeStopped(many.leadId()));
		homes.put("RESULT_RULED_OUT", new Named(resultRuledOut(), List.of("PROPERTY", "UNIT")));
		return homes;
	}

	/** The block, the eligibility for an agreement and the published reads answer the same stop of the home. */
	@Test
	void blockAndEligibility_casesOfTheHome_eachSituation() throws Exception {
		Map<String, Named> homes = homesOfCases();
		Map<String, List<Object>> expected = new LinkedHashMap<>();
		Map<String, List<Object>> found = new LinkedHashMap<>();
		for (Map.Entry<String, Named> home : homes.entrySet()) {
			String leadId = home.getValue().leadId();
			// An agreement needs the account of an owner, which a landlord record is not
			List<String> groups = new ArrayList<>(home.getValue().stops());
			groups.add("OWNER");
			expected.put(home.getKey(), List.of("USABLE", unitReasons(home.getValue()), "USABLE", quoted(groups)));

			JsonNode read = blockOk(sale, leadId).path("readiness");
			Result eligibility = api.get(sale, LEADS + "/" + leadId + "/brokerage-eligibility");

			SurveyApiTestSupport.ok(eligibility);
			found.put(home.getKey(), List.of(read.path("state").asString(), read.path("units").path(0).path("reasons").toString(),
					eligibility.body().path("basisState").asString(),
					eligibility.body().path("units").path(0).path("reasonGroups").toString()));
		}

		assertEquals(lines(expected), lines(found));
		for (Named home : homes.values()) {
			assertUnitReasons(home.leadId(), unitReasons(home));
		}
	}

	/** Nobody knows the owner of the home any more: it is stopped whatever its cases say, and both ways to read answer so. */
	@Test
	void blockAndEligibility_casesOfAHomeWithoutOwner_suspended() throws Exception {
		Home home = answeredAbout("Facts Named No Owner", SAME);
		jdbc.update("delete from property_ownerships where property_id = ?", home.propertyId());

		JsonNode read = blockOk(sale, home.leadId()).path("readiness");
		Result eligibility = api.get(sale, LEADS + "/" + home.leadId() + "/brokerage-eligibility");

		SurveyApiTestSupport.ok(eligibility);
		assertEquals(List.of("SUSPENDED", "[\"PROPERTY_STOP\"]", "SUSPENDED", "[\"BASIS\",\"PROPERTY\",\"OWNER\"]"),
				List.of(read.path("state").asString(), read.path("units").path(0).path("reasons").toString(),
						eligibility.body().path("basisState").asString(),
						eligibility.body().path("units").path(0).path("reasonGroups").toString()));
		assertSetReadAgrees(home.leadId());
	}

	private static String unitReasons(Named home) {
		return quoted(home.stops().stream().map(stop -> stop + "_STOP").toList());
	}

	/** As the text of a JSON array. */
	private static String quoted(List<String> texts) {
		return texts.stream().map(text -> "\"" + text + "\"").collect(Collectors.joining(",", "[", "]"));
	}

	// ==================== the two ways to read ====================

	/** What the state holds of the cases, as values: the text of an owner or of an answer leaves out whom it names. */
	private static List<Object> casesOf(IntakeState state) {
		List<Object> values = new ArrayList<>(Arrays.asList(state.effectiveOrNull(), state.forcedPropertyId(), state.readings()));
		state.cases().forEach(facts -> values.add(Arrays.asList(facts.row().getId(), facts.side(), facts.candidateOrNull(),
				facts.propertyOwnerOrNull(), facts.otherOwnerOrNull(), facts.waitingProofs().stream().map(OwnerProof::getId).toList(),
				facts.answers(), facts.canBind())));
		return values;
	}

	/** Each read in a transaction of its own, so that no row of the one reaches the other. */
	private <T> T inTransaction(Function<IntakeLead, T> read, String leadId) {
		return new TransactionTemplate(transactionManager).execute(status -> read.apply(leads.systemFacts(List.of(leadId)).get(leadId)));
	}

	@Test
	void read_togetherOrOneByOne_sameCases() throws Exception {
		arrangeRecords();
		arrangeAccounts();
		Instant now = Instant.now();
		int cases = 0;
		for (String leadId : jdbc.queryForList("select distinct lead_id from inventory_intakes order by lead_id", String.class)) {
			List<Object> oneByOne = inTransaction(lead -> casesOf(evaluator.read(lead, now)), leadId);

			assertEquals(oneByOne, inTransaction(lead -> casesOf(evaluator.readToShow(lead, now)), leadId));
			cases += inTransaction(lead -> evaluator.readToShow(lead, now).cases().size(), leadId);
		}
		assertTrue(cases > ofRecords.size() + ofAccounts.size(), "the leads have cases to compare");
	}

	/** Whether the transaction holds a row of this lead, whichever module loaded it. */
	private boolean holds(String leadId) {
		return entityManager.unwrap(Session.class).getStatistics().getEntityKeys().stream()
				.anyMatch(row -> String.valueOf(row).contains(leadId));
	}

	/**
	 * A block and a check context are read in a transaction that writes the access log, so nothing it holds may be let go. Asked
	 * of a lead that no case names: the read loads its own leads again, so they would be there after a clear as well.
	 */
	@Test
	void readToShow_whatTheTransactionLoaded_staysLoaded() throws Exception {
		arrangeRecords();
		String unrelated = ofRecords.get("NO_CASE").leadId();

		boolean stillLoaded = inTransaction(lead -> {
			leads.systemFacts(List.of(unrelated));
			assertTrue(holds(unrelated), "the unrelated lead is loaded");
			assertTrue(evaluator.readToShow(lead, Instant.now()).cases().size() > 1);
			return holds(unrelated);
		}, ofRecords.get("MANY").leadId());

		assertTrue(stillLoaded);
	}

	// ==================== the statements ====================

	/** The other sides of the cases, each used once for an intake. */
	private record Others(List<Home> homes, List<String> earlierHomes, List<Passed> open, List<Passed> winners) {
	}

	private Others others(int each) throws Exception {
		Others others = new Others(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
		for (int number = 0; number < each; number++) {
			others.homes().add(home("Count Home " + number));
			others.earlierHomes().add(earlierHome(owner()));
			others.open().add(ofRecord("Count Open " + number));
			others.winners().add(ofRecord("Count Winner " + number));
		}
		return others;
	}

	/** So many cases of every kind around this intake: open and decided, answered or not, with homes and with other intakes. */
	private Passed surrounded(Passed passed, Others others, int each) {
		PaperOwnerFixture paper = paperOwners();
		String intakeId = intakeId(passed.leadId());
		for (int number = 0; number < each; number++) {
			Home home = others.homes().get(number);
			String earlier = others.earlierHomes().get(number);
			open(passed, home.propertyId());
			open(passed, earlier);
			paper.pairOpen(intakeId, intakeId(others.open().get(number).leadId()));
			answered(decided(passed, home.propertyId()), proofInForce(passed.leadId()), home.owner(), SAME, OTHER);
			decided(passed, earlier);
			paper.pairDecided(intakeId, intakeId(home.leadId()));
			paper.pairDecided(intakeId, intakeId(others.winners().get(number).leadId()));
		}
		assertEquals(7 * each, count("select count(*) from inventory_duplicate_cases where intake_id = ?", intakeId));
		return passed;
	}

	private long blockStatements(Passed passed) {
		IntakeActor assignee = new IntakeActor(new IntakeViewer(sale.userId(), false), true, false, false);
		return counter.count(() -> assertEquals("OPEN", blocks.block(passed.leadId(), assignee).caseState()));
	}

	private long contextStatements(Passed passed) {
		IntakeActor checker = new IntakeActor(new IntakeViewer(manager.userId(), true), false, true, true);
		String proofId = proofInForce(passed.leadId());
		return counter.count(() -> assertEquals(proofId, ownerChecks.context(passed.leadId(), checker).proofId()));
	}

	@Test
	void blockAndContext_fewCasesOrMany_sameStatements() throws Exception {
		Others others = others(4);
		Passed fewOfRecord = surrounded(ofRecord("Count Few"), others, 1);
		Passed manyOfRecord = surrounded(ofRecord("Count Many"), others, 4);
		Passed fewOfAccount = surrounded(ofAccount("Facts Count Account Few", owner(), true), others, 1);
		Passed manyOfAccount = surrounded(ofAccount("Facts Count Account Many", owner(), true), others, 4);

		assertEquals(List.of(blockStatements(fewOfRecord), blockStatements(fewOfAccount), contextStatements(fewOfAccount)),
				List.of(blockStatements(manyOfRecord), blockStatements(manyOfAccount), contextStatements(manyOfAccount)));
	}

	private long blockStatements(Passed passed, String caseState) {
		return counter.count(() -> assertEquals(caseState, blocks.block(passed.leadId(), checker()).caseState()));
	}

	/** The set read of the units of this lead's home. */
	private long setReadStatements(Home home) {
		Set<String> units = Set.copyOf(jdbc.queryForList("select id from units where property_id = ?", String.class, home.propertyId()));
		return counter.count(() -> assertEquals(units.size(), unitIntakes.forUnits(units).size()));
	}

	/** This intake waited behind another one that is gone by now. */
	private void waitedBehindOneThatIsGone(Passed winner, String waitingLeadId) {
		paperOwners().pairDecided(intakeId(waitingLeadId), intakeId(winner.leadId()));
		paperOwners().withdraw(proofInForce(winner.leadId()), Instant.now());
	}

	/** Pin (property-create PL-47): who has to be checked again costs two accounts and the set read of a home no statement. */
	@Test
	void heldSide_statementCounts() throws Exception {
		Passed winner = ofAccount("Facts Held Winner", owner(), true);
		Passed waiting = ofAccount("Facts Held Waiting", owner(), true);
		paperOwners().pairDecided(intakeId(waiting.leadId()), intakeId(winner.leadId()));
		List<Long> counted = new ArrayList<>(List.of(blockStatements(waiting, "WAITING")));
		paperOwners().withdraw(proofInForce(winner.leadId()), Instant.now());
		counted.add(blockStatements(waiting, "DECIDED"));
		Home ofAnAccount = homeOfAccount("Facts Held Account Home", owner());
		waitedBehindOneThatIsGone(ofAccount("Facts Held Gone", owner(), true), ofAnAccount.leadId());
		counted.add(setReadStatements(ofAnAccount));
		Home ofARecord = home("Facts Held Record Home");
		waitedBehindOneThatIsGone(ofRecord("Held Gone Record"), ofARecord.leadId());
		counted.add(setReadStatements(ofARecord));

		assertEquals(List.of(34L, 34L, 19L, 20L), counted);
	}

	private IntakeActor checker() {
		return new IntakeActor(new IntakeViewer(manager.userId(), true), false, true, true);
	}

	private long checkContextStatements(Passed passed) {
		String proofId = proofInForce(passed.leadId());
		return counter.count(() -> assertEquals(proofId, checkContexts.read(passed.leadId(), checker(), null).proofId()));
	}

	/** Evidence that waits, with the number of a landlord to whom no answer of the cases leads from the result. */
	private long contextOfResultStatements(Passed passed) {
		String record = (String) jdbc.queryForMap("select party_id from inventory_owner_proofs where id = ?",
				proofInForce(passed.leadId())).get("party_id");
		String proofId = paperOwners().waiting(intakeId(passed.leadId()), record);
		jdbc.update("update inventory_owner_proofs set typed_phone = (select phone from landlord_parties where id = ?)"
				+ " where id = ?", record, proofId);
		return counter.count(() -> {
			PaperCheckContext context = checkContexts.read(passed.leadId(), checker(), null);
			assertEquals(proofId, context.proofId());
			assertFalse(context.boundByAnswer());
		});
	}

	private long withdrawalStatements(Passed passed) {
		String proofId = proofInForce(passed.leadId());
		return counter.count(() -> assertEquals(proofId, withdrawalReads.read(passed.leadId(), checker(), null)
				.landlord().proofId()));
	}

	/** The one unit of the lead's result, as the assigned Sale reads its eligibility. */
	private long eligibilityStatements(String leadId) {
		StaffViewer viewer = new StaffViewer(sale.userId(), Set.of("ROLE_SALE"));
		return counter.count(() -> assertEquals(1, eligibilities.forLead(leadId, viewer).units().size()));
	}

	/** A request that waits for the answer of its account. */
	private record Requested(Passed passed, TestUser account, Issued issued) {
	}

	private Requested requested(String text) throws Exception {
		TestUser account = owner();
		Passed passed = selectedHouse(text);
		return new Requested(passed, account, onAccountPath(() -> issued(passed.leadId(), address(account))));
	}

	/** So many cases of every kind around an intake that nobody has confirmed yet. */
	private Requested besideCases(Requested requested, Others others, int each) {
		PaperOwnerFixture paper = paperOwners();
		String intakeId = intakeId(requested.passed().leadId());
		for (int number = 0; number < each; number++) {
			open(requested.passed(), others.homes().get(number).propertyId());
			paper.ruledSame(open(requested.passed(), others.earlierHomes().get(number)), null);
			paper.pairOpen(intakeId, intakeId(others.open().get(number).leadId()));
			paper.pairDecided(intakeId, intakeId(others.winners().get(number).leadId()));
		}
		return requested;
	}

	private long detailStatements(Requested requested) {
		return counter.count(() -> assertEquals("HOUSE", confirmations.details(requested.account().userId(),
				requested.issued().requestId(), requested.issued().code()).assetType()));
	}

	/** A lead with a result whose home was surveyed again elsewhere, so that its cases stand around a later intake. */
	private Passed afterResult(String text) throws Exception {
		Passed before = house(unique(text));
		completedOnPaper(before, "Lê Thị Hồ Sơ", recordPhone());
		Passed after = newSurvey(before, text + " Again");
		selected(after.leadId(), after.spaceIds());
		acceptedNow(after.leadId(), paperOwners().record(recordPhone()));
		return after;
	}

	/**
	 * So many cases of every kind that name this home, none of which puts it in dispute, for the first that did would end the
	 * read: intakes of other leads were found to be it, by its own address and by the intake it came from, or to be another one.
	 */
	private Home named(Home home, Others others, int each) {
		for (int number = 0; number < each; number++) {
			Passed one = others.open().get(number);
			Passed another = others.winners().get(number);
			answered(decided(one, home.propertyId()), proofInForce(one.leadId()), home.owner(), SAME);
			answered(paperOwners().pairDecided(intakeId(one.leadId()), intakeId(home.leadId())), proofInForce(one.leadId()),
					home.owner(), SAME);
			different(another, home.propertyId());
		}
		return home;
	}

	private long blockStatements(Home home) {
		return counter.count(() -> assertEquals(List.of(), blocks.block(home.leadId(), checker()).readiness().units().getFirst()
				.reasons()));
	}

	/** Each path with one case of every kind and with four. */
	@Test
	void otherReads_fewCasesOrMany_sameStatements() throws Exception {
		Others others = others(4);
		Map<String, Long> few = new LinkedHashMap<>();
		Map<String, Long> many = new LinkedHashMap<>();
		for (int each : List.of(1, 4)) {
			Map<String, Long> counted = each == 1 ? few : many;
			Passed waiting = surrounded(ofRecord("Count Read " + each), others, each);
			counted.put("check context", checkContextStatements(waiting));
			counted.put("check context, cases of a later intake", contextOfResultStatements(
					surrounded(afterResult("Facts Count Context " + each), others, each)));
			counted.put("withdrawals", withdrawalStatements(waiting));
			counted.put("request details", detailStatements(besideCases(requested("Facts Count Request " + each), others, each)));
			counted.put("eligibility, cases of a later intake", eligibilityStatements(
					surrounded(afterResult("Facts Count Result " + each), others, each).leadId()));
			Home home = named(home("Facts Count Named " + each), others, each);
			counted.put("eligibility, cases of the home", eligibilityStatements(home.leadId()));
			counted.put("block, cases of the home", blockStatements(home));
		}

		assertEquals(few, many);
	}
}
