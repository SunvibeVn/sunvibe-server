package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.usecase.intake.InventoryIntakeReadinessUseCase;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeUseCase;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * What the answers of managers about two owners mean for an intake that waits, for a link and for a restoration
 * (property-create paper-owner spec 4.10), read through the API with the switch on. The rulings and the answers are written by
 * the fixture; the commands that write them have tests of their own. Needs Docker.
 */
class CaseOwnerAnswerReadingApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Phạm Văn Trả Lời";
	private static final String SAME = "SAME_PERSON";
	private static final String OTHER = "OTHER_PERSON";

	/** About 30 metres north of the next one. */
	private static final BigDecimal STEP = new BigDecimal("0.0002700");
	private static final BigDecimal LONGITUDE = new BigDecimal("108.1234567");

	@Autowired
	private InventoryIntakeReadinessUseCase readiness;

	@Autowired
	private UnitIntakeUseCase unitIntakes;

	@Override
	String phonePrefix() {
		return "0826";
	}

	// ==================== who owns what ====================

	/** A record's home, the result of a lead that was completed a day ago. */
	private record Home(String propertyId, String record, String leadId) {

		OwnerRef owner() {
			return OwnerRef.party(record);
		}
	}

	private Home homeOf(String record, String text) throws Exception {
		Passed passed = house(unique(text));
		onAccountPath(() -> createdHouse(passed, owner()));
		paperOwners().paperResult(passed.leadId(), record, Instant.now().minusSeconds(86_400));
		return new Home((String) intakeRow(passed.leadId()).get("result_property_id"), record, passed.leadId());
	}

	private Home home(String text) throws Exception {
		return homeOf(paperOwners().record(recordPhone()), text);
	}

	/** Evidence of a record that has no home yet, accepted hours ago on the intake of this house. */
	private Passed waiting(String text, String record, long secondsAgo) throws Exception {
		Passed passed = selectedHouse(text);
		paperOwners().accepted(intakeId(passed.leadId()), record, Instant.now().minusSeconds(secondsAgo));
		return passed;
	}

	private String codeOf(String propertyId) {
		return jdbc.queryForObject("select property_code from properties where id = ?", String.class, propertyId);
	}

	private Result link(Passed passed, String propertyId) throws Exception {
		return linkTarget(passed.leadId(), propertyId, passed.spaceIds(), List.of(unitOf(propertyId)));
	}

	private Result restore(String leadId) throws Exception {
		return api.post(sale, base(leadId) + "/restoration", Map.of("expectedVersion", versionOf(sale, leadId)));
	}

	private void assertWaits(String leadId) throws Exception {
		JsonNode block = blockOk(sale, leadId);
		assertEquals("CASE_OPEN", block.path("status").asString(), block.toString());
		assertEquals("WAITING", block.path("caseState").asString(), block.toString());
	}

	private void assertForcedTo(String leadId, String propertyId) throws Exception {
		JsonNode block = blockOk(sale, leadId);
		assertEquals("OWNER_CONFIRMED", block.path("status").asString(), block.toString());
		assertEquals(codeOf(propertyId), block.path("forcedPropertyCode").asString(), block.toString());
	}

	/** The result of this lead is usable and its units carry exactly these reasons, read alone and in the set read. */
	private void assertUnitReasons(String leadId, String reasons) throws Exception {
		JsonNode read = blockOk(leader, leadId).path("readiness");
		assertEquals("USABLE", read.path("state").asString(), read.toString());
		assertEquals(1, read.path("units").size(), read.toString());
		assertEquals(reasons, read.path("units").path(0).path("reasons").toString(), read.toString());
		new UnitIntakeParity(unitIntakes, readiness, jdbc).check(leadId);
	}

	private void assertNotDisputed(String leadId) throws Exception {
		assertUnitReasons(leadId, "[]");
	}

	private void assertDisputed(String leadId) throws Exception {
		assertUnitReasons(leadId, "[\"PROPERTY_STOP\"]");
	}

	// ==================== a link and a restoration ====================

	/** Another lead of the landlord goes on to their home, although an intake of the same person under another record waits there. */
	@Test
	void link_samePersonElsewhere_ok() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed third = house(unique("Link Third"));
		acceptedEvidence(third, NAME, recordPhone());
		Home home = homeOf(partyOf(third.leadId()), "Link Home");
		Passed rival = waiting("Link Rival", paper.record(recordPhone()), 7200);
		String caseId = paper.caseDecided(intakeId(rival.leadId()), home.propertyId());
		assertRefused(409, "INTAKE_DISPUTED", link(third, home.propertyId()));

		paper.answered(caseId, proofInForce(rival.leadId()), home.owner(), SAME);

		assertEquals(200, link(third, home.propertyId()).status());
		assertWaits(rival.leadId());
	}

	/** Also when the evidence that a manager ruled about is over by now: what it showed stays. */
	@Test
	void link_otherPerson_409() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed third = house(unique("Link Other Third"));
		acceptedEvidence(third, NAME, recordPhone());
		Home home = homeOf(partyOf(third.leadId()), "Link Other Home");
		Passed rival = waiting("Link Other Rival", paper.record(recordPhone()), 7200);
		String caseId = paper.caseDecided(intakeId(rival.leadId()), home.propertyId());
		paper.answered(caseId, proofInForce(rival.leadId()), home.owner(), OTHER);

		assertRefused(409, "INTAKE_DISPUTED", link(third, home.propertyId()));
	}

	@Test
	void link_paperOnAnAccountsHomeEnded_staysRefused() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		TestUser owner = owner();
		Passed first = house(unique("Link Account Home"));
		onAccountPath(() -> createdHouse(first, owner));
		String propertyId = (String) intakeRow(first.leadId()).get("result_property_id");
		Passed rival = waiting("Link Account Rival", paper.record(recordPhone()), 7200);
		String proofId = proofInForce(rival.leadId());
		String caseId = paper.caseDecided(intakeId(rival.leadId()), propertyId);
		paper.withdraw(proofId, Instant.now());
		Passed third = house(unique("Link Account Third"));
		onAccountPath(() -> checked(third, owner));

		assertRefused(409, "INTAKE_DISPUTED", onAccountPath(() -> link(third, propertyId)));
		paper.answered(caseId, proofId, OwnerRef.user(owner.userId()), OTHER);
		assertRefused(409, "INTAKE_DISPUTED", onAccountPath(() -> link(third, propertyId)));

		paper.answered(caseId, proofId, OwnerRef.user(owner.userId()), SAME);
		assertEquals(200, onAccountPath(() -> link(third, propertyId)).status());
	}

	/** The landlord withdrew their evidence at their own home and came back with new evidence. */
	private Home cameBack(String text) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home home = home(text);
		paper.withdraw(proofInForce(home.leadId()), Instant.now().minusSeconds(3600));
		paper.accepted(intakeId(home.leadId()), home.record(), Instant.now().minusSeconds(60));
		return home;
	}

	@Test
	void restore_samePerson_ok() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home home = cameBack("Restore Same");
		Passed rival = waiting("Restore Same Rival", paper.record(recordPhone()), 7200);
		String caseId = paper.caseDecided(intakeId(rival.leadId()), home.propertyId());
		assertRefused(409, "INTAKE_DISPUTED", restore(home.leadId()));

		paper.answered(caseId, proofInForce(rival.leadId()), home.owner(), SAME);

		Result answer = restore(home.leadId());
		assertEquals(200, answer.status(), answer.rawBody());
		assertWaits(rival.leadId());
	}

	@Test
	void restore_otherPersonWhoseEvidenceEnded_409() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home home = cameBack("Restore Other");
		Passed rival = waiting("Restore Other Rival", paper.record(recordPhone()), 7200);
		String proofId = proofInForce(rival.leadId());
		String caseId = paper.caseDecided(intakeId(rival.leadId()), home.propertyId());
		paper.answered(caseId, proofId, home.owner(), OTHER);
		paper.withdraw(proofId, Instant.now());

		assertRefused(409, "INTAKE_DISPUTED", restore(home.leadId()));
	}

	// ==================== one intake, several pairs (PL-35) ====================

	/** A house whose evidence a manager accepted, this many steps north of the base point of its test. */
	private Passed onPaperAt(String text, BigDecimal base, int steps, String phone) throws Exception {
		Passed passed = fixture.whole(leader, sale, "HOUSE", unique(text), base.add(STEP.multiply(BigDecimal.valueOf(steps))),
				LONGITUDE);
		acceptedEvidence(passed, NAME, phone);
		return passed;
	}

	private String openCaseOf(String leadId) {
		return jdbc.queryForObject("select id from inventory_duplicate_cases where intake_id = ? and status = 'OPEN'", String.class,
				intakeId(leadId));
	}

	private void assertHeldByACase(Passed passed) throws Exception {
		Result answer = createTarget(passed.leadId(), null);
		assertEquals(200, answer.status(), answer.rawBody());
		assertEquals("CASE_OPEN", answer.body().path("status").asString(), answer.rawBody());
	}

	private String completedHome(Passed passed) throws Exception {
		readyToComplete(passed);
		return completed(passed.leadId()).path("propertyId").asString();
	}

	/** Three houses in a row, 30 metres apart: the middle one meets both others, which do not meet each other. */
	private record Row(Passed first, Passed middle, Passed second, String firstCase, String secondCase, String firstHome,
			String secondHome) {
	}

	/**
	 * The middle intake is one home with the first by a ruling, and "same person" there. With {@code bound} its evidence is
	 * of the first winner's record before the second winner opens the second case, else the second answer is about the record
	 * that it had until then. Both winners complete.
	 */
	private Row row(BigDecimal base, boolean bound) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed first = onPaperAt("Row First", base, 1, recordPhone());
		OwnerRef firstRecord = OwnerRef.party(partyOf(first.leadId()));
		Passed middle = onPaperAt("Row Middle", base, 0, recordPhone());
		String ownProof = proofInForce(middle.leadId());
		assertHeldByACase(middle);
		String firstCase = openCaseOf(middle.leadId());
		paper.ruledSame(firstCase, intakeId(first.leadId()));
		paper.answered(firstCase, ownProof, firstRecord, SAME);
		if (bound) {
			paper.accepted(intakeId(middle.leadId()), firstRecord.id(), Instant.now().minusSeconds(60));
		}

		Passed second = onPaperAt("Row Second", base, -1, recordPhone());
		assertHeldByACase(second);
		String secondCase = openCaseOf(second.leadId());
		paper.ruledSame(secondCase, intakeId(second.leadId()));
		paper.answered(secondCase, proofInForce(middle.leadId()), OwnerRef.party(partyOf(second.leadId())), SAME);
		if (!bound) {
			paper.accepted(intakeId(middle.leadId()), firstRecord.id(), Instant.now().minusSeconds(60));
		}
		return new Row(first, middle, second, firstCase, secondCase, completedHome(first), completedHome(second));
	}

	@Test
	void samePerson_twoPairs_firstBinds() throws Exception {
		Row row = row(new BigDecimal("16.1010000"), true);

		assertForcedTo(row.middle().leadId(), row.firstHome());
		assertRefused(409, "INTAKE_CREATE_NOT_ALLOWED", createTarget(row.middle().leadId(), null));
		assertRefused(400, "LINK_MAPPING_INVALID", link(row.middle(), row.secondHome()));
		assertNotDisputed(row.first().leadId());
		assertNotDisputed(row.second().leadId());
		assertEquals(200, link(row.middle(), row.firstHome()).status());
	}

	/** Nobody said yet that the first winner's record, which the intake has now, is the second winner. */
	@Test
	void samePerson_secondPair_askedAboutTheFirstRecord() throws Exception {
		Row row = row(new BigDecimal("16.1020000"), false);
		assertWaits(row.middle().leadId());
		assertDisputed(row.second().leadId());
		assertNotDisputed(row.first().leadId());

		paperOwners().answered(row.secondCase(), proofInForce(row.middle().leadId()),
				OwnerRef.party(partyOf(row.second().leadId())), SAME);

		assertForcedTo(row.middle().leadId(), row.firstHome());
		assertNotDisputed(row.second().leadId());
	}

	private interface Step {
		void on(Passed winner) throws Exception;
	}

	/** No home comes out of a create of this intake. */
	private void assertMakesNoHome(Passed passed) throws Exception {
		createTarget(passed.leadId(), null);
		assertWaits(passed.leadId());
		Result answer = complete(sale, passed.leadId(), versionOf(sale, passed.leadId()), "0".repeat(64));
		assertEquals(409, answer.status(), answer.rawBody());
		assertEquals(0, count("select count(*) from properties where intake_id = ?", intakeId(passed.leadId())));
	}

	private void winnerGone(String text, Step beforeTheSecondRuling, Step afterIt) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed winner = fixture.parts(leader, sale, "WHOLE_BUILDING", unique(text + " Winner"), "P101", "P102");
		selected(winner.leadId(), winner.spaceIds().subList(0, 1));
		String record = paper.record(recordPhone());
		paper.accepted(intakeId(winner.leadId()), record, Instant.now().minusSeconds(14_400));
		Passed middle = waiting(text, paper.record(recordPhone()), 7200);
		String firstCase = paper.pairDecided(intakeId(middle.leadId()), intakeId(winner.leadId()));
		paper.answered(firstCase, proofInForce(middle.leadId()), OwnerRef.party(record), SAME);
		paper.accepted(intakeId(middle.leadId()), record, Instant.now().minusSeconds(60));

		beforeTheSecondRuling.on(winner);
		Home second = home(text + " Second Home");
		String secondCase = paper.caseDecided(intakeId(middle.leadId()), second.propertyId());
		paper.answered(secondCase, proofInForce(middle.leadId()), second.owner(), SAME);
		afterIt.on(winner);

		assertMakesNoHome(middle);
		assertNotDisputed(second.leadId());
	}

	/** Its answers speak of nobody once the winner is gone, so the intake is tied nowhere and waits for the second home. */
	@Test
	void samePerson_winnerGone_tiesNothing() throws Exception {
		Step nothing = winner -> {
		};
		winnerGone("Winner Closed Before", winner -> close(winner.leadId()), nothing);
		winnerGone("Winner Closed After", nothing, winner -> close(winner.leadId()));
		winnerGone("Winner Selects Again", nothing, winner -> selected(winner.leadId(), winner.spaceIds().subList(1, 2)));
	}

	/** An intake of the landlord of the first home; at the second one a manager said "same person". Answers the second lead. */
	private Home besideASecondHome(String leadId, Home first) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		paper.accepted(intakeId(leadId), first.record(), Instant.now().minusSeconds(60));
		paper.caseDecided(intakeId(leadId), first.propertyId());
		Home second = home("Second Home");
		String secondCase = paper.caseDecided(intakeId(leadId), second.propertyId());
		paper.answered(secondCase, proofInForce(leadId), second.owner(), SAME);
		return second;
	}

	@Test
	void samePerson_homeOfEqualOwners_ties() throws Exception {
		Home first = home("Equal Owners Home");
		Passed middle = selectedHouse("Equal Owners");

		Home second = besideASecondHome(middle.leadId(), first);

		assertForcedTo(middle.leadId(), first.propertyId());
		assertNotDisputed(first.leadId());
		assertNotDisputed(second.leadId());
	}

	/** No answer binds an intake beside a result of its lead: both pairs hold it. */
	@Test
	void samePerson_leadWithResult_tiedElsewhere_waits() throws Exception {
		Home first = home("Beside A Result Home");
		Passed before = house(unique("Beside A Result"));
		completedOnPaper(before, NAME, recordPhone());
		Passed later = newSurvey(before, "Beside A Result Later");
		selected(later.leadId(), later.spaceIds());

		Home second = besideASecondHome(later.leadId(), first);

		assertWaits(later.leadId());
		assertNotDisputed(second.leadId());
	}
}
