package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.integration.AuthStaffContactAdapter;
import vn.sunvibe.property.core.application.shared.external.user.StaffContactPort;
import vn.sunvibe.property.core.application.usecase.intake.InventoryIntakeReadinessUseCase;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeUseCase;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * The readiness of results whose home a landlord record owns (property-create paper-owner spec 4.7, 4.9), read for one lead
 * in the block and for a set of units. Each story runs once per kind of read. A context of its own, for the switch in front
 * of the staff phones. Needs Docker.
 */
@Import(PaperReadinessApiPostgresTest.StaffContactSwitch.class)
class PaperReadinessApiPostgresTest extends IntakeApiTestBase {

	private static final List<String> NONE = List.of();
	private static final List<String> STOP = List.of("PROPERTY_STOP");

	@Autowired
	private InventoryIntakeReadinessUseCase readiness;

	@Autowired
	private UnitIntakeUseCase unitIntakes;

	@Autowired
	private SwitchedStaffContact staffContact;

	/** The first call or meeting of every story, then the stop of it, then what comes after the stop. */
	private final Instant called = Instant.now().minusSeconds(7200);
	private final Instant beforeTheStop = called.plusSeconds(600);
	private final Instant stopped = called.plusSeconds(1200);
	private final Instant afterTheStop = called.plusSeconds(1800);

	@Override
	String phonePrefix() {
		return "0835";
	}

	@AfterEach
	void askTheRealStaffPhones() {
		staffContact.answer = null;
	}

	// ==================== the two reads ====================

	/** What a lead reads at one step: the state of its result, its reasons, and the reasons of each of its units. */
	private record Read(String leadId, String state, List<String> reasons, List<String> unitReasons) {
	}

	@FunctionalInterface
	private interface Step {

		void reads(Read... expected) throws Exception;
	}

	@FunctionalInterface
	private interface Stop {

		void on(PaperOwnerFixture paper, String proofId, Instant at);
	}

	private static Read usable(Passed lead, String... unitReasons) {
		return new Read(lead.leadId(), "USABLE", NONE, List.of(unitReasons));
	}

	private static Read suspended(Passed lead, List<String> unitReasons, String... reasons) {
		return new Read(lead.leadId(), "SUSPENDED", List.of(reasons), unitReasons);
	}

	private static Read ended(Passed lead, String reason) {
		return new Read(lead.leadId(), "ENDED", List.of(reason), NONE);
	}

	/** The block of each lead says exactly this. */
	private void perLead(Read... expected) throws Exception {
		for (Read read : expected) {
			JsonNode block = blockOk(leader, read.leadId()).path("readiness");
			String text = block.toString();
			assertEquals(read.state(), block.path("state").asString(), text);
			assertEquals(read.reasons(), texts(block.path("reasons")), text);
			assertEquals("NONE".equals(read.state()), block.path("units").isEmpty(), text);
			for (JsonNode unit : block.path("units")) {
				assertEquals(read.unitReasons(), texts(unit.path("reasons")), text);
				assertEquals(read.unitReasons().isEmpty(), unit.path("usable").asBoolean(), text);
			}
		}
	}

	private static List<String> texts(JsonNode array) {
		List<String> texts = new ArrayList<>();
		array.forEach(value -> texts.add(value.asString()));
		return texts;
	}

	private UnitIntakeParity parity() {
		return new UnitIntakeParity(unitIntakes, readiness, jdbc);
	}

	/**
	 * One set read of every unit of these leads, and of a lead with a user's home, says for each lead what its block says. A
	 * story names every lead with a result on its homes: the set read answers them all.
	 */
	private Step inOneCall() throws Exception {
		Passed ofUser = house(unique("User Beside"));
		createdHouse(ofUser, owner());
		return expected -> parity().check(Stream.concat(Stream.of(ofUser.leadId()), Arrays.stream(expected).map(Read::leadId))
				.toArray(String[]::new));
	}

	// ==================== homes ====================

	/** A home with the results of two leads, each naming accepted evidence of the record that owns it. */
	private record Home(String propertyId, String unitId, String record, String phone, Passed first, String firstProof,
			Passed second) {
	}

	private Home home(PaperOwnerFixture paper) throws Exception {
		String street = unique("Paper Two Leads");
		TestUser owner = owner();
		Passed first = house(street);
		JsonNode result = createdHouse(first, owner);
		String propertyId = result.path("propertyId").asString();
		String unitId = result.path("units").path(0).path("unitId").asString();
		Passed second = house(street);
		linked(second, owner, propertyId, List.of(unitId));
		String phone = recordPhone();
		String record = paper.record(phone);
		String firstProof = paper.paperResult(first.leadId(), record, called);
		paper.paperResult(second.leadId(), record, called);
		return new Home(propertyId, unitId, record, phone, first, firstProof, second);
	}

	private void linked(Passed passed, TestUser owner, String propertyId, List<String> unitIds) throws Exception {
		checked(passed, owner);
		SurveyApiTestSupport.ok(linkTarget(passed.leadId(), propertyId, passed.spaceIds(), unitIds));
		available(passed.leadId(), passed.spaceIds(), "VACANT");
		completed(passed.leadId());
	}

	/** A home with the result of one lead. */
	private record Single(Passed lead, String propertyId, String accountProof, String paperProof) {
	}

	private Single single(PaperOwnerFixture paper, String record, Instant calledAt) throws Exception {
		Passed lead = house(unique("Paper One Lead"));
		String propertyId = createdHouse(lead, owner()).path("propertyId").asString();
		String accountProof = proofIdOf(lead.leadId());
		return new Single(lead, propertyId, accountProof, paper.paperResult(lead.leadId(), record, calledAt));
	}

	private String rowOf(Passed lead) {
		return (String) intakeRow(lead.leadId()).get("id");
	}

	private void resultNames(Passed lead, String proofId) {
		jdbc.update("update inventory_intakes set proof_id = ? where id = ?", proofId, rowOf(lead));
	}

	private void recordRow(String propertyId, String record) {
		jdbc.update("insert into property_ownerships (id, property_id, party_id, relation_type, verification_state, valid_from,"
						+ " created_at) values (?, ?, ?, 'OWNER', 'VERIFIED', ?, ?)", ids.generateId(), propertyId, record,
				today().minusDays(3), Timestamp.from(called));
	}

	/** The manager's decision on the open case of this property; the answer must be 200. */
	private void decideSameAsset(String propertyId) throws Exception {
		Map<String, Object> row = jdbc.queryForMap("select id, version from inventory_duplicate_cases"
				+ " where candidate_property_id = ? and status = 'OPEN'", propertyId);
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("outcome", "SAME_ASSET");
		body.put("proceedingIntakeId", null);
		body.put("basis", "Checked both files");
		body.put("expectedVersion", row.get("version"));
		SurveyApiTestSupport.ok(api.post(manager, CASES + "/" + row.get("id") + "/decision", body));
	}

	// ==================== the stories: the record ====================

	private void acceptedPaper(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Single home = single(paper, paper.record(recordPhone()), called);

		step.reads(usable(home.lead()));
	}

	private void staffPhone(Step step) throws Exception {
		Home home = home(paperOwners());
		TestUser employee = survey.user("Paper Staff", "SALE");
		jdbc.update("update users set phone_key = ? where id = ?", home.phone(), employee.userId());

		step.reads(suspended(home.first(), STOP, "OWNER_NOT_ELIGIBLE"), suspended(home.second(), STOP, "OWNER_NOT_ELIGIBLE"));

		jdbc.update("delete from user_roles where user_id = ? and role_id = (select id from roles where name = 'SALE')",
				employee.userId());
		step.reads(usable(home.first()), usable(home.second()));
	}

	private void recordStopped(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home home = home(paper);
		Single another = single(paper, home.record(), called);
		step.reads(usable(home.first()), usable(home.second()), usable(another.lead()));

		paper.stopAll(home.record());

		step.reads(suspended(home.first(), STOP, "OWNER_NOT_CONFIRMED", "OWNER_NOT_ELIGIBLE"),
				suspended(home.second(), STOP, "OWNER_NOT_CONFIRMED", "OWNER_NOT_ELIGIBLE"),
				suspended(another.lead(), STOP, "OWNER_NOT_CONFIRMED", "OWNER_NOT_ELIGIBLE"));
	}

	private void recordActiveAgain(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home home = home(paper);

		paper.stopAll(home.record());
		paper.active(home.record());

		step.reads(suspended(home.first(), NONE, "OWNER_NOT_CONFIRMED"), suspended(home.second(), NONE, "OWNER_NOT_CONFIRMED"));
	}

	private void recheck(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home home = home(paper);

		paper.recheck(home.record(), stopped);
		step.reads(suspended(home.first(), STOP, "OWNER_RECHECK_REQUIRED"), suspended(home.second(), STOP, "OWNER_RECHECK_REQUIRED"));
		paper.phone(home.record(), null);
		step.reads(suspended(home.first(), STOP, "OWNER_RECHECK_REQUIRED"), suspended(home.second(), STOP, "OWNER_RECHECK_REQUIRED"));

		paper.phone(home.record(), home.phone());
		paper.recheck(home.record(), null);
		step.reads(usable(home.first()), usable(home.second()));
	}

	/** No OWNER row, one that ended, two of one record, and two records. */
	private void unknownOwner(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String record = paper.record(recordPhone());
		List<Single> homes = List.of(single(paper, record, called), single(paper, record, called), single(paper, record, called),
				single(paper, record, called));
		jdbc.update("delete from property_ownerships where property_id = ?", homes.get(0).propertyId());
		jdbc.update("update property_ownerships set valid_from = ?, valid_to = ? where property_id = ?", today().minusDays(9),
				today().minusDays(1), homes.get(1).propertyId());
		recordRow(homes.get(2).propertyId(), record);
		recordRow(homes.get(3).propertyId(), paper.record(recordPhone()));

		step.reads(homes.stream().map(home -> suspended(home.lead(), STOP, "OWNER_NOT_CONFIRMED", "OWNER_NOT_ELIGIBLE"))
				.toArray(Read[]::new));
	}

	private void portSilent(Step step) throws Exception {
		Home home = home(paperOwners());

		staffContact.answer = phones -> Map.of();

		step.reads(suspended(home.first(), STOP, "OWNER_NOT_ELIGIBLE"), suspended(home.second(), STOP, "OWNER_NOT_ELIGIBLE"));
	}

	private Home portFails() throws Exception {
		Home home = home(paperOwners());
		staffContact.answer = phones -> {
			throw new IllegalStateException("The read of " + phones + " failed");
		};
		return home;
	}

	// ==================== the stories: the proof that the result names ====================

	private void resultNamesUnacceptedPaper(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String record = paper.record(recordPhone());
		Single home = single(paper, record, called);

		resultNames(home.lead(), paper.waiting(rowOf(home.lead()), record));

		step.reads(suspended(home.lead(), NONE, "OWNER_NOT_CONFIRMED"));
	}

	private void resultNamesPaperOfAnotherRecord(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Single home = single(paper, paper.record(recordPhone()), called);

		resultNames(home.lead(), paper.accepted(rowOf(home.lead()), paper.record(recordPhone()), called));

		step.reads(suspended(home.lead(), NONE, "OWNER_NOT_CONFIRMED"));
	}

	private void resultNamesAnAccountProof(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Single home = single(paper, paper.record(recordPhone()), called);

		jdbc.update("update inventory_owner_proofs set voided_at = ? where id = ?", Timestamp.from(stopped), home.paperProof());
		jdbc.update("update inventory_owner_proofs set voided_at = null where id = ?", home.accountProof());
		resultNames(home.lead(), home.accountProof());

		step.reads(suspended(home.lead(), NONE, "OWNER_NOT_CONFIRMED"));
	}

	// ==================== the stories: the later check ====================

	/** A withdrawal and a correction read alike. */
	private void stopOfOneProof(Step step, Stop stop) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home home = home(paper);
		Read firstWaits = suspended(home.first(), NONE, "OWNER_NOT_CONFIRMED");

		stop.on(paper, home.firstProof(), stopped);
		step.reads(firstWaits, usable(home.second(), "PROPERTY_STOP"));
		paper.waiting(rowOf(home.first()), home.record());
		step.reads(firstWaits, usable(home.second(), "PROPERTY_STOP"));
		paper.accepted(rowOf(home.first()), home.record(), beforeTheStop);
		step.reads(firstWaits, usable(home.second(), "PROPERTY_STOP"));

		paper.accepted(rowOf(home.first()), home.record(), afterTheStop);
		step.reads(firstWaits, usable(home.second()));
	}

	private void laterCheckOnTheLeadItself(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home home = home(paper);
		paper.withdraw(home.firstProof(), stopped);

		paper.accepted(rowOf(home.second()), home.record(), afterTheStop);

		step.reads(suspended(home.first(), NONE, "OWNER_NOT_CONFIRMED"), suspended(home.second(), NONE, "OWNER_NOT_CONFIRMED"));
	}

	private void laterCheckWhoseLeadCloses(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home home = home(paper);
		paper.withdraw(home.firstProof(), stopped);
		paper.accepted(rowOf(home.first()), home.record(), afterTheStop);
		step.reads(suspended(home.first(), NONE, "OWNER_NOT_CONFIRMED"), usable(home.second()));

		close(home.first().leadId());

		step.reads(ended(home.first(), "WITHDRAWN"), usable(home.second()));
	}

	/** The check stays when the lead then selects again: only the mark on its old source stops the units it had. */
	private void laterCheckOnALaterRow(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String street = unique("Paper Building");
		TestUser owner = owner();
		Passed first = fixture.parts(leader, sale, "WHOLE_BUILDING", street, "P101", "P102");
		checked(first, owner);
		SurveyApiTestSupport.ok(createTarget(first.leadId(), first.spaceIds().getFirst()));
		available(first.leadId(), first.spaceIds(), "VACANT");
		String propertyId = completed(first.leadId()).path("propertyId").asString();
		List<String> unitIds = first.spaceIds().stream().map(spaceId -> jdbc.queryForObject("select unit_id"
				+ " from inventory_unit_mappings where intake_id = ? and space_id = ?", String.class, rowOf(first), spaceId)).toList();
		Passed second = fixture.parts(leader, sale, "WHOLE_BUILDING", street, "P101", "P102");
		linked(second, owner, propertyId, unitIds);
		String record = paper.record(recordPhone());
		String firstProof = paper.paperResult(first.leadId(), record, called);
		paper.paperResult(second.leadId(), record, called);

		paper.withdraw(firstProof, stopped);
		fixture.requalify(leader, first.checklistId(), "OTHER");
		Passed again = fixture.revisit(leader, sale, first.leadId(), "PARTS", "WHOLE_BUILDING", unique("Paper Building Again"),
				"P101", "P102");
		selected(first.leadId(), again.spaceIds());
		step.reads(ended(first, "REQUALIFIED"), usable(second, "PROPERTY_STOP", "UNIT_STOP"));
		String later = paper.accepted(rowOf(first), record, afterTheStop);
		step.reads(ended(first, "REQUALIFIED"), usable(second, "UNIT_STOP"));

		selected(first.leadId(), again.spaceIds().subList(0, 1));
		assertEquals(1, count("select count(*) from inventory_owner_proofs where id = ? and voided_at is not null", later));
		step.reads(ended(first, "REQUALIFIED"), usable(second, "UNIT_STOP"));
	}

	private void laterCheckThatEnds(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home home = home(paper);
		paper.withdraw(home.firstProof(), stopped);
		Read withdrawn = suspended(home.first(), NONE, "OWNER_NOT_CONFIRMED");
		String later = paper.accepted(rowOf(home.first()), home.record(), afterTheStop);
		step.reads(withdrawn, usable(home.second()));

		paper.cancel(later, Instant.now());
		step.reads(withdrawn, usable(home.second(), "PROPERTY_STOP"));

		paper.accepted(rowOf(home.first()), home.record(), afterTheStop);
		step.reads(withdrawn, usable(home.second()));
		paper.stopAll(home.record());
		paper.active(home.record());
		step.reads(withdrawn, suspended(home.second(), STOP, "OWNER_NOT_CONFIRMED"));
	}

	private void laterCheckOnAnotherHome(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home home = home(paper);
		paper.withdraw(home.firstProof(), stopped);

		Single another = single(paper, home.record(), afterTheStop);

		step.reads(suspended(home.first(), NONE, "OWNER_NOT_CONFIRMED"), usable(home.second(), "PROPERTY_STOP"),
				usable(another.lead()));
	}

	/** The rival's case is written by SQL: a rival that an account confirmed would dispute the home by itself. */
	private void laterCheckOfALeadWithoutResult(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Home home = home(paper);
		Passed rival = house(unique("Paper Rival"));
		selected(rival.leadId(), rival.spaceIds());
		Timestamp decided = Timestamp.from(called);
		jdbc.update("insert into inventory_duplicate_cases (id, intake_id, candidate_property_id, pair_key, scope_hash, signal,"
						+ " status, outcome, decided_at, created_at) values (?, ?, ?, ?, 'scope', 'ADDRESS', 'DECIDED', 'SAME_ASSET', ?,"
						+ " ?)", ids.generateId(), rowOf(rival), home.propertyId(), "P:" + ids.generateId(), decided, decided);
		Read noResult = new Read(rival.leadId(), "NONE", NONE, NONE);
		step.reads(usable(home.first()), usable(home.second()), noResult);

		paper.withdraw(home.firstProof(), stopped);
		paper.accepted(rowOf(rival), home.record(), afterTheStop);

		step.reads(suspended(home.first(), NONE, "OWNER_NOT_CONFIRMED"), usable(home.second(), "PROPERTY_STOP"), noResult);
	}

	// ==================== the stories: a user's home ====================

	private void acceptedPaperOfAnotherOwner(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String street = unique("Paper Against Account");
		TestUser owner = owner();
		Passed first = house(street);
		String propertyId = createdHouse(first, owner).path("propertyId").asString();
		Passed rival = house(street);
		checked(rival, owner);
		SurveyApiTestSupport.ok(createTarget(rival.leadId(), null));
		decideSameAsset(propertyId);
		step.reads(usable(first));

		paper.accepted(rowOf(rival), paper.record(recordPhone()), Instant.now());

		step.reads(usable(first, "PROPERTY_STOP"));
	}

	private void usersHomeWithARecordRow(Step step) throws Exception {
		Passed lead = house(unique("Paper Beside Account"));
		String propertyId = createdHouse(lead, owner()).path("propertyId").asString();
		step.reads(usable(lead));

		recordRow(propertyId, paperOwners().record(recordPhone()));

		step.reads(usable(lead, "PROPERTY_STOP"));
	}

	// ==================== the stories: what a manager said about two owners (spec 4.10) ====================

	/** A record's home, and another lead's evidence of a second record that waits there by a ruling. */
	private record Ruled(Passed lead, OwnerRef owner, Passed rival, String rivalProof, String caseId) {
	}

	private Ruled ruled(PaperOwnerFixture paper) throws Exception {
		String record = paper.record(recordPhone());
		Single home = single(paper, record, called);
		Passed rival = house(unique("Paper Ruled Rival"));
		selected(rival.leadId(), rival.spaceIds());
		String proof = paper.accepted(rowOf(rival), paper.record(recordPhone()), called);
		return new Ruled(home.lead(), OwnerRef.party(record), rival, proof, paper.caseDecided(rowOf(rival), home.propertyId()));
	}

	private void samePerson(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Ruled home = ruled(paper);
		paper.answered(home.caseId(), home.rivalProof(), home.owner(), "SAME_PERSON");

		step.reads(usable(home.lead()));
	}

	private void otherPerson(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Ruled home = ruled(paper);
		paper.answered(home.caseId(), home.rivalProof(), home.owner(), "OTHER_PERSON");

		step.reads(usable(home.lead(), "PROPERTY_STOP"));

		paper.answered(home.caseId(), home.rivalProof(), home.owner(), "SAME_PERSON");
		step.reads(usable(home.lead()));
	}

	private void noAnswer(Step step) throws Exception {
		step.reads(usable(ruled(paperOwners()).lead(), "PROPERTY_STOP"));
	}

	private void samePersonThenNewOwner(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Ruled home = ruled(paper);
		paper.answered(home.caseId(), home.rivalProof(), home.owner(), "SAME_PERSON");
		step.reads(usable(home.lead()));

		paper.accepted(rowOf(home.rival()), paper.record(recordPhone()), Instant.now());

		step.reads(usable(home.lead(), "PROPERTY_STOP"));
	}

	private void otherAccountAccepted(Step step) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String street = unique("Paper After Two Accounts");
		TestUser owner = owner();
		Passed first = house(street);
		String propertyId = createdHouse(first, owner).path("propertyId").asString();
		Passed rival = house(street);
		checked(rival, owner());
		SurveyApiTestSupport.ok(createTarget(rival.leadId(), null));
		decideSameAsset(propertyId);
		step.reads(usable(first, "PROPERTY_STOP"));

		String proof = paper.accepted(rowOf(rival), paper.record(recordPhone()), Instant.now());
		String caseId = jdbc.queryForObject("select id from inventory_duplicate_cases where candidate_property_id = ?", String.class,
				propertyId);
		paper.answered(caseId, proof, OwnerRef.user(owner.userId()), "SAME_PERSON");

		step.reads(usable(first, "PROPERTY_STOP"));
	}

	// ==================== one lead ====================

	@Test
	void acceptedPaper_usable() throws Exception {
		acceptedPaper(this::perLead);
	}

	/** A phone that an account of the staff holds; it ends with the role, and nobody restores anything. */
	@Test
	void staffPhone_pauses_endsAlone() throws Exception {
		staffPhone(this::perLead);
	}

	@Test
	void recordStopped_everyResultPauses() throws Exception {
		recordStopped(this::perLead);
	}

	@Test
	void recordActiveAgain_oldPaperStaysDead() throws Exception {
		recordActiveAgain(this::perLead);
	}

	/** Also with the phone released. */
	@Test
	void recheck_pauses_endsAlone() throws Exception {
		recheck(this::perLead);
	}

	@Test
	void unknownOwner_suspended() throws Exception {
		unknownOwner(this::perLead);
	}

	@Test
	void resultNamesUnacceptedPaper_notConfirmed() throws Exception {
		resultNamesUnacceptedPaper(this::perLead);
	}

	@Test
	void resultNamesPaperOfAnotherRecord_notConfirmed() throws Exception {
		resultNamesPaperOfAnotherRecord(this::perLead);
	}

	/** The account's proof is in force again, so that only its owner closes the result. */
	@Test
	void resultNamesAnAccountProofOnARecordsHome_notConfirmed() throws Exception {
		resultNamesAnAccountProof(this::perLead);
	}

	/** Neither new evidence nor a call made before the withdrawal ends it for the other lead; the next call does. */
	@Test
	void withdrawal_otherLeads_laterCheckOnly() throws Exception {
		stopOfOneProof(this::perLead, PaperOwnerFixture::withdraw);
	}

	@Test
	void correction_otherLeads_laterCheckOnly() throws Exception {
		stopOfOneProof(this::perLead, PaperOwnerFixture::correct);
	}

	@Test
	void laterCheck_onTheLeadItself_counts() throws Exception {
		laterCheckOnTheLeadItself(this::perLead);
	}

	@Test
	void laterCheck_staysWhenItsLeadCloses() throws Exception {
		laterCheckWhoseLeadCloses(this::perLead);
	}

	@Test
	void laterCheck_onALaterRowOfTheLead_counts() throws Exception {
		laterCheckOnALaterRow(this::perLead);
	}

	@Test
	void laterCheck_cancelledOrOlderThanTheLastStop_doesNotCount() throws Exception {
		laterCheckThatEnds(this::perLead);
	}

	@Test
	void laterCheck_onAnotherHomeOfTheRecord_doesNotCount() throws Exception {
		laterCheckOnAnotherHome(this::perLead);
	}

	@Test
	void laterCheck_ofALeadWithoutResult_doesNotCount() throws Exception {
		laterCheckOfALeadWithoutResult(this::perLead);
	}

	/** On a user's home, the first accepted evidence of a record on the waiting intake shows another owner. */
	@Test
	void acceptedPaperOfAnotherOwner_disputesTheHome() throws Exception {
		acceptedPaperOfAnotherOwner(this::perLead);
	}

	@Test
	void usersHomeWithARecordRow_stops() throws Exception {
		usersHomeWithARecordRow(this::perLead);
	}

	/** Nobody but the landlord themselves owns the home: another record of the same person disputes nothing. */
	@Test
	void readiness_samePerson_homeNotDisputed() throws Exception {
		samePerson(this::perLead);
	}

	/** Until a later answer about that owner. */
	@Test
	void readiness_otherPerson_homeDisputed() throws Exception {
		otherPerson(this::perLead);
	}

	@Test
	void readiness_noAnswer_homeDisputed() throws Exception {
		noAnswer(this::perLead);
	}

	/** An answer speaks of one owner: the next one is asked about again. */
	@Test
	void readiness_samePersonThenNewOwner_disputedAgain() throws Exception {
		samePersonThenNewOwner(this::perLead);
	}

	/** Two accounts met there once, and no answer about a record lifts that. */
	@Test
	void readiness_accountHome_otherAccountAccepted_forGood() throws Exception {
		otherAccountAccepted(this::perLead);
	}

	/** A phone that the answer leaves out is not known to be nobody's on the staff. */
	@Test
	void portSilent_closes() throws Exception {
		portSilent(this::perLead);
	}

	@Test
	void portFails_readEnds() throws Exception {
		Home home = portFails();

		Result answer = block(leader, home.second().leadId());

		assertEquals(500, answer.status(), answer.rawBody());
		assertFalse(answer.rawBody().contains(home.phone().substring(3)), "the answer names no phone");
	}

	// ==================== a set of units ====================

	@Test
	void acceptedPaper_usable_forUnitsMatches() throws Exception {
		acceptedPaper(inOneCall());
	}

	@Test
	void staffPhone_pauses_endsAlone_forUnitsMatches() throws Exception {
		staffPhone(inOneCall());
	}

	@Test
	void recordStopped_everyResultPauses_forUnitsMatches() throws Exception {
		recordStopped(inOneCall());
	}

	@Test
	void recordActiveAgain_oldPaperStaysDead_forUnitsMatches() throws Exception {
		recordActiveAgain(inOneCall());
	}

	@Test
	void recheck_pauses_endsAlone_forUnitsMatches() throws Exception {
		recheck(inOneCall());
	}

	@Test
	void unknownOwner_suspended_forUnitsMatches() throws Exception {
		unknownOwner(inOneCall());
	}

	@Test
	void resultNamesUnacceptedPaper_notConfirmed_forUnitsMatches() throws Exception {
		resultNamesUnacceptedPaper(inOneCall());
	}

	@Test
	void resultNamesPaperOfAnotherRecord_notConfirmed_forUnitsMatches() throws Exception {
		resultNamesPaperOfAnotherRecord(inOneCall());
	}

	@Test
	void resultNamesAnAccountProofOnARecordsHome_notConfirmed_forUnitsMatches() throws Exception {
		resultNamesAnAccountProof(inOneCall());
	}

	@Test
	void withdrawal_otherLeads_laterCheckOnly_forUnitsMatches() throws Exception {
		stopOfOneProof(inOneCall(), PaperOwnerFixture::withdraw);
	}

	@Test
	void correction_otherLeads_laterCheckOnly_forUnitsMatches() throws Exception {
		stopOfOneProof(inOneCall(), PaperOwnerFixture::correct);
	}

	@Test
	void laterCheck_onTheLeadItself_counts_forUnitsMatches() throws Exception {
		laterCheckOnTheLeadItself(inOneCall());
	}

	@Test
	void laterCheck_staysWhenItsLeadCloses_forUnitsMatches() throws Exception {
		laterCheckWhoseLeadCloses(inOneCall());
	}

	@Test
	void laterCheck_onALaterRowOfTheLead_counts_forUnitsMatches() throws Exception {
		laterCheckOnALaterRow(inOneCall());
	}

	@Test
	void laterCheck_cancelledOrOlderThanTheLastStop_doesNotCount_forUnitsMatches() throws Exception {
		laterCheckThatEnds(inOneCall());
	}

	@Test
	void laterCheck_onAnotherHomeOfTheRecord_doesNotCount_forUnitsMatches() throws Exception {
		laterCheckOnAnotherHome(inOneCall());
	}

	@Test
	void laterCheck_ofALeadWithoutResult_doesNotCount_forUnitsMatches() throws Exception {
		laterCheckOfALeadWithoutResult(inOneCall());
	}

	@Test
	void acceptedPaperOfAnotherOwner_disputesTheHome_forUnitsMatches() throws Exception {
		acceptedPaperOfAnotherOwner(inOneCall());
	}

	@Test
	void usersHomeWithARecordRow_stops_forUnitsMatches() throws Exception {
		usersHomeWithARecordRow(inOneCall());
	}

	@Test
	void readiness_samePerson_homeNotDisputed_forUnitsMatches() throws Exception {
		samePerson(inOneCall());
	}

	@Test
	void readiness_otherPerson_homeDisputed_forUnitsMatches() throws Exception {
		otherPerson(inOneCall());
	}

	@Test
	void readiness_noAnswer_homeDisputed_forUnitsMatches() throws Exception {
		noAnswer(inOneCall());
	}

	@Test
	void readiness_samePersonThenNewOwner_disputedAgain_forUnitsMatches() throws Exception {
		samePersonThenNewOwner(inOneCall());
	}

	@Test
	void readiness_accountHome_otherAccountAccepted_forGood_forUnitsMatches() throws Exception {
		otherAccountAccepted(inOneCall());
	}

	@Test
	void portSilent_closes_forUnitsMatches() throws Exception {
		portSilent(inOneCall());
	}

	@Test
	void portFails_readEnds_forUnitsThrows() throws Exception {
		Home home = portFails();

		assertThrows(IllegalStateException.class, () -> unitIntakes.forUnits(List.of(home.unitId())));
	}

	@Test
	void stoppedRecordBesideAUsersHome_onlyTheUsersIsUsable() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String record = paper.record(recordPhone());
		Single ofRecord = single(paper, record, called);
		paper.stopAll(record);
		Passed ofUser = house(unique("User Beside"));
		createdHouse(ofUser, owner());

		parity().check(ofRecord.lead().leadId(), ofUser.leadId());

		perLead(suspended(ofRecord.lead(), STOP, "OWNER_NOT_CONFIRMED", "OWNER_NOT_ELIGIBLE"), usable(ofUser));
	}

	/** The staff phones as the provider answers them, or as a test says. */
	@TestConfiguration
	static class StaffContactSwitch {

		@Bean
		@Primary
		SwitchedStaffContact switchedStaffContact(AuthStaffContactAdapter real) {
			return new SwitchedStaffContact(real);
		}
	}

	static final class SwitchedStaffContact implements StaffContactPort {

		private final StaffContactPort real;
		private volatile Function<Set<String>, Map<String, Boolean>> answer;

		private SwitchedStaffContact(StaffContactPort real) {
			this.real = real;
		}

		@Override
		public Map<String, Boolean> standings(Set<String> phones) {
			Function<Set<String>, Map<String, Boolean>> set = answer;
			return set == null ? real.standings(phones) : set.apply(phones);
		}
	}
}
