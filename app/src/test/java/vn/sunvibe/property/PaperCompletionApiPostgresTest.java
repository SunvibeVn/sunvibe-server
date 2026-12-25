package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.property.core.application.service.intake.IntakeCompletionService;
import vn.sunvibe.property.core.domain.policy.intake.AddressNormalizer;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * Completion on accepted evidence on paper (property-create paper-owner spec 4.11, 6.1, 6.2), with the switch on. Needs Docker.
 */
class PaperCompletionApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Hoàn Tất";
	private static final String WARD_NAME = "Hải Châu";
	private static final String PHONE_REFUSED = "LANDLORD_PHONE_REFUSED";

	@Override
	String phonePrefix() {
		return "0899";
	}

	/** What a completion names: the intake's version and the preview that the assignee read. */
	private record Attempt(Passed passed, long version, String hash) {

		String leadId() {
			return passed.leadId();
		}
	}

	/** Accepted evidence, a create target and today's availability, and the preview of it. */
	private Attempt ready(String text) throws Exception {
		return ready(house(unique(text)), recordPhone());
	}

	private Attempt ready(Passed passed, String phone) throws Exception {
		acceptedEvidence(passed, NAME, phone);
		readyToComplete(passed);
		return attempt(passed);
	}

	private Attempt attempt(Passed passed) throws Exception {
		return new Attempt(passed, versionOf(sale, passed.leadId()), previewOk(passed.leadId()).path("previewHash").asString());
	}

	private Result completion(Attempt attempt) throws Exception {
		return complete(sale, attempt.leadId(), attempt.version(), attempt.hash());
	}

	private JsonNode completionOk(Attempt attempt) throws Exception {
		Result answer = completion(attempt);
		assertEquals(200, answer.status(), answer.rawBody());
		return answer.body();
	}

	/** The completion is refused, and the intake, its evidence, the record and their trails are as before. */
	private void assertNotCompleted(int status, String code, Attempt attempt, String... fields) throws Exception {
		assertNothingStored(status, code, attempt.leadId(), () -> completion(attempt), fields);
		assertNull(intakeRow(attempt.leadId()).get("proof_id"));
	}

	private int propertiesAt(String address) {
		return count("select count(*) from properties where street = ?", address);
	}

	/** A home of an account at this address, which a create at the same address meets. */
	private String accountHome(String address) throws Exception {
		String owner = owner().userId();
		String id = property(owner, WARD, WARD_NAME, address, "HOUSE", AddressNormalizer.normalize(address));
		ownership(id, owner);
		return id;
	}

	private int casesOf(String leadId) {
		return count("select count(*) from inventory_duplicate_cases where ? in (intake_id, candidate_intake_id)", intakeId(leadId));
	}

	private List<Map<String, Object>> ownershipsOf(String propertyId) {
		return jdbc.queryForList("select user_id, party_id, relation_type, verification_state, valid_from, valid_to"
				+ " from property_ownerships where property_id = ?", propertyId);
	}

	private static Map<String, Object> verifiedOwner(String party) {
		Map<String, Object> row = new TreeMap<>();
		row.put("user_id", null);
		row.put("party_id", party);
		row.put("relation_type", "OWNER");
		row.put("verification_state", "VERIFIED");
		row.put("valid_from", Date.valueOf(today()));
		row.put("valid_to", null);
		return row;
	}

	private String unitOf(String propertyId) {
		return jdbc.queryForObject("select id from units where property_id = ?", String.class, propertyId);
	}

	// ==================== create ====================

	@Test
	void create_whole() throws Exception {
		String phone = recordPhone();
		String address = unique("Paper Whole");
		Attempt attempt = ready(house(address), phone);
		String lead = attempt.leadId();
		String proof = proofInForce(lead);
		String party = partyOf(lead);
		int roles = count("select count(*) from user_roles");
		int mails = count("select count(*) from auth_email_notifications");

		JsonNode result = completionOk(attempt);

		assertEquals("CREATE", result.path("mode").asString());
		assertTrue(result.path("propertyCode").asString().matches("SV-HOU-\\d{6}"));
		String home = result.path("propertyId").asString();
		Map<String, Object> property = jdbc.queryForMap("select * from properties where id = ?", home);
		assertNull(property.get("owner_id"));
		assertEquals(address, property.get("street"));
		assertEquals("Whole house, " + WARD_NAME, property.get("title"));
		assertEquals("WHOLE", property.get("rental_layout"));
		assertEquals(List.of(verifiedOwner(party)), ownershipsOf(home).stream().map(TreeMap::new).toList());
		Map<String, Object> unit = jdbc.queryForMap("select * from units where property_id = ?", home);
		assertEquals(result.path("propertyCode").asString(), unit.get("unit_code"));
		assertEquals("AVAILABLE", unit.get("availability_state"));
		Map<String, Object> row = intakeRow(lead);
		assertEquals("COMPLETED", row.get("status"));
		assertEquals(proof, row.get("proof_id"));
		assertEquals(home, row.get("result_property_id"));
		assertEquals(roles, count("select count(*) from user_roles"));
		assertEquals(mails, count("select count(*) from auth_email_notifications"));
		assertHistoryNamesNobody(lead, party, phone);
		JsonNode block = blockOk(sale, lead);
		assertEquals("CHECKED", block.path("paperOwner").path("state").asString());
		assertEquals("USABLE", block.path("readiness").path("state").asString(), block.path("readiness").toString());
		assertEquals(0, accessRows(lead, PHONE_REFUSED));
	}

	private void assertHistoryNamesNobody(String lead, String party, String phone) {
		List<Map<String, Object>> entries = jdbc.queryForList("select * from owner_lead_activities where lead_id = ?"
				+ " and type = 'INVENTORY_INTAKE_COMPLETED'", lead);
		assertEquals(1, entries.size());
		assertEquals(intakeId(lead), entries.getFirst().get("reference_id"));
		String text = entries.getFirst().toString();
		assertTrue(text.contains(sale.userId()), "the staff member who completed");
		for (String hidden : List.of(NAME, party, phone.substring(3))) {
			assertFalse(text.contains(hidden), "the entry names the landlord");
		}
	}

	@Test
	void create_parts() throws Exception {
		Passed passed = fixture.parts(leader, sale, "WHOLE_BUILDING", unique("Paper Parts"), "P1", "P2", "P3");
		List<String> two = passed.spaceIds().subList(0, 2);
		selected(passed.leadId(), two);
		recorded(passed.leadId(), NAME, recordPhone());
		accepted(manager, passed.leadId());
		SurveyApiTestSupport.ok(createTarget(passed.leadId(), two.get(1)));
		available(passed.leadId(), two, "VACANT");
		String party = partyOf(passed.leadId());

		JsonNode result = completed(passed.leadId());

		String home = result.path("propertyId").asString();
		assertEquals(2, result.path("units").size());
		List<Map<String, Object>> units = jdbc.queryForList("select unit_code from units where property_id = ? order by location_label",
				home);
		assertEquals("P1", units.get(0).get("unit_code"));
		assertEquals(result.path("propertyCode").asString(), units.get(1).get("unit_code"));
		assertEquals(2, count("select count(*) from inventory_unit_mappings where intake_id = ?", intakeId(passed.leadId())));
		assertEquals(List.of(verifiedOwner(party)), ownershipsOf(home).stream().map(TreeMap::new).toList());
	}

	// ==================== link ====================

	/** A second lead of the landlord for the same home, whose evidence was accepted, linked to the result of the first. */
	private record Linked(Attempt attempt, String home, String firstLead) {
	}

	private Linked linked(String text) throws Exception {
		String phone = recordPhone();
		String address = unique(text);
		Attempt first = ready(house(address), phone);
		String home = completionOk(first).path("propertyId").asString();
		Passed second = house(address);
		acceptedEvidence(second, NAME, phone);
		SurveyApiTestSupport.ok(linkTarget(second.leadId(), home, second.spaceIds(), List.of(unitOf(home))));
		available(second.leadId(), second.spaceIds(), "VACANT");
		return new Linked(attempt(second), home, first.leadId());
	}

	@Test
	void link_ok_verifiesTheOwnerRow() throws Exception {
		Linked linked = linked("Paper Link");
		String lead = linked.attempt().leadId();
		jdbc.update("update property_ownerships set verification_state = 'UNVERIFIED' where property_id = ?", linked.home());
		String proof = proofInForce(lead);

		JsonNode result = completionOk(linked.attempt());

		assertEquals("LINK", result.path("mode").asString());
		assertEquals(linked.home(), result.path("propertyId").asString());
		assertEquals(List.of(verifiedOwner(partyOf(lead))), ownershipsOf(linked.home()).stream().map(TreeMap::new).toList());
		assertEquals(1, count("select count(*) from units where property_id = ?", linked.home()));
		assertEquals(proof, intakeRow(lead).get("proof_id"));
		String used = (String) intakeRow(lead).get("used_versions");
		assertTrue(used.contains(linked.home()) && used.contains(unitOf(linked.home())), used);
	}

	/** The landlord of the home stopped on another lead: a call from before says nothing about it, a later one does. */
	@Test
	void complete_linkBeforeAStop_409() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Linked withdrawn = linked("Paper Link Withdrawn");
		String firstProof = proofInForce(withdrawn.firstLead());
		paper.withdraw(firstProof, Instant.now());
		assertNotCompleted(409, "OWNER_PROOF_REQUIRED", withdrawn.attempt());
		paper.withdraw(firstProof, Instant.now().minusSeconds(3600));
		completionOk(withdrawn.attempt());

		Linked corrected = linked("Paper Link Corrected");
		paper.correct(proofInForce(corrected.firstLead()), Instant.now());
		assertNotCompleted(409, "OWNER_PROOF_REQUIRED", corrected.attempt());
	}

	@Test
	void complete_stopOnAnotherHome_200() throws Exception {
		String phone = recordPhone();
		Attempt elsewhere = ready(house(unique("Paper Elsewhere")), phone);
		completionOk(elsewhere);
		Attempt here = ready(house(unique("Paper Here")), phone);
		paperOwners().withdraw(proofInForce(elsewhere.leadId()), Instant.now());

		completionOk(here);
	}

	// ==================== repeat and failure ====================

	/** The stored result, whatever became of the landlord's phone; nobody is asked about it. */
	@Test
	void complete_repeat() throws Exception {
		String phone = recordPhone();
		Attempt attempt = ready(house(unique("Paper Repeat")), phone);
		JsonNode first = completionOk(attempt);
		becomesStaffPhone(phone);
		ports.reset();

		JsonNode second = completionOk(attempt);

		assertEquals(first, second);
		assertEquals(0, ports.calls());
		assertEquals(0, accessRows(attempt.leadId(), PHONE_REFUSED));
	}

	/** A trigger stands for the failing write. */
	@ParameterizedTest
	@ValueSource(strings = { "properties", "units", "property_ownerships", "inventory_unit_mappings", "inventory_intakes",
			"inventory_intake_events", "owner_lead_activities" })
	void complete_failure_storesNothing(String table) throws Exception {
		String address = unique("Paper Failure");
		Attempt attempt = ready(house(address), recordPhone());
		String party = partyOf(attempt.leadId());
		List<Object> before = storedOf(attempt.leadId());
		jdbc.execute("create or replace function fail_the_write() returns trigger language plpgsql as"
				+ " $$ begin raise exception 'injected'; end $$");
		jdbc.execute("create trigger fail_the_write before insert or update on " + table
				+ " for each row execute function fail_the_write()");
		try {
			assertEquals(500, completion(attempt).status());
		} finally {
			jdbc.execute("drop trigger fail_the_write on " + table);
		}

		assertEquals(before, storedOf(attempt.leadId()));
		assertEquals(0, propertiesAt(address));
		assertEquals(0, count("select count(*) from property_ownerships where party_id = ?", party));
		assertEquals(0, count("select count(*) from inventory_unit_mappings where intake_id = ?", intakeId(attempt.leadId())));
		assertEquals(0, count("select count(*) from owner_lead_activities where lead_id = ? and type = 'INVENTORY_INTAKE_COMPLETED'",
				attempt.leadId()));
		completionOk(attempt);
	}

	// ==================== the staff phone (spec 6.2, PL-26) ====================

	@Test
	void complete_phoneBecameStaff_refused() throws Exception {
		String phone = recordPhone();
		String address = unique("Paper Staff Phone");
		Attempt attempt = ready(house(address), phone);
		String lead = attempt.leadId();
		accountHome(address);
		becomesStaffPhone(phone);

		assertNotCompleted(409, "CONCURRENT_MODIFICATION", new Attempt(attempt.passed(), attempt.version() - 1, attempt.hash()));
		assertNotCompleted(409, "INTAKE_PREVIEW_STALE", new Attempt(attempt.passed(), attempt.version(), "y".repeat(64)));
		assertEquals(0, accessRows(lead, PHONE_REFUSED));

		assertNotCompleted(400, "LANDLORD_CONTACT_NOT_ACCEPTED", attempt, "phone");
		assertEquals(0, casesOf(lead), "the home of the account at this address was not looked for");
		assertEquals(List.of(new TreeMap<>(Map.of("user_id", sale.userId(), "intake_id", intakeId(lead), "party_id", partyOf(lead)))),
				jdbc.queryForList("select user_id, intake_id, party_id from inventory_access_logs where lead_id = ? and action = ?",
						lead, PHONE_REFUSED).stream().map(TreeMap::new).toList());

		assertNotCompleted(400, "LANDLORD_CONTACT_NOT_ACCEPTED", attempt, "phone");
		assertEquals(1, accessRows(lead, PHONE_REFUSED), "one row an hour");
	}

	/** An acceptance and a completion of one user share the row of the hour. */
	@Test
	void complete_phoneRefusedBefore_noSecondRow() throws Exception {
		Attempt attempt = ready("Paper Phone Row");
		String lead = attempt.leadId();
		jdbc.update("insert into inventory_access_logs (user_id, lead_id, intake_id, party_id, action, accessed_at) values (?, ?, ?, ?,"
				+ " ?, ?)", sale.userId(), lead, intakeId(lead), partyOf(lead), PHONE_REFUSED,
				Timestamp.from(Instant.now().minusSeconds(600)));
		ports.staffContact(LandlordTestPorts.Mode.LEAVES_OUT);

		assertNotCompleted(400, "LANDLORD_CONTACT_NOT_ACCEPTED", attempt, "phone");

		assertEquals(1, accessRows(lead, PHONE_REFUSED));
		ports.staffContact(LandlordTestPorts.Mode.REAL);
		completionOk(attempt);
	}

	@Test
	void complete_phoneLogFails_same400() throws Exception {
		Attempt attempt = ready("Paper Phone Log");
		String lead = attempt.leadId();
		ports.staffContact(LandlordTestPorts.Mode.LEAVES_OUT);
		Logger logger = (Logger) LoggerFactory.getLogger(IntakeCompletionService.class);
		ListAppender<ILoggingEvent> lines = new ListAppender<>();
		lines.start();
		logger.addAppender(lines);
		try {
			whileLogFails(PHONE_REFUSED, () -> {
				assertNotCompleted(400, "LANDLORD_CONTACT_NOT_ACCEPTED", attempt, "phone");
				return null;
			});
		} finally {
			logger.detachAppender(lines);
		}

		assertEquals(0, accessRows(lead, PHONE_REFUSED));
		assertEquals(1, lines.list.size());
		assertEquals(Level.WARN, lines.list.getFirst().getLevel());
		String line = lines.list.getFirst().getFormattedMessage();
		for (String hidden : List.of(lead, intakeId(lead), partyOf(lead), proofInForce(lead), sale.userId(), NAME)) {
			assertFalse(line.contains(hidden), "the line names a row or a person");
		}
	}

	@Test
	void complete_portThrows_storesNothing() throws Exception {
		Attempt attempt = ready("Paper Port Fails");
		List<Object> before = storedOf(attempt.leadId());
		ports.staffContact(LandlordTestPorts.Mode.FAILS);

		assertEquals(500, completion(attempt).status());

		assertEquals(before, storedOf(attempt.leadId()));
		assertEquals(0, accessRows(attempt.leadId(), PHONE_REFUSED));
	}

	// ==================== what may have changed since the preview ====================

	@Test
	void complete_afterRecheck_stale() throws Exception {
		Attempt attempt = ready("Paper Recheck");
		jdbc.update("update landlord_parties set checked_at = checked_at + interval '1 minute' where id = ?", partyOf(attempt.leadId()));

		assertNotCompleted(409, "INTAKE_PREVIEW_STALE", attempt);
	}

	private interface Change {
		void on(String intakeId, String proofId, String partyId);
	}

	@Test
	void complete_evidenceGone_409() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Map<String, Change> changes = new TreeMap<>(Map.of(
				"voided", (intake, proof, party) -> voided(proof),
				"withdrawn", (intake, proof, party) -> paper.withdraw(proof, Instant.now()),
				"cancelled", (intake, proof, party) -> paper.cancel(proof, Instant.now()),
				"refused", (intake, proof, party) -> paper.refuse(paper.waiting(intake, party), "OTHER", "NOT_ASKED", manager.userId()),
				"recorded again", (intake, proof, party) -> paper.waiting(intake, party),
				"record stopped", (intake, proof, party) -> paper.stopAll(party),
				"record in use after a stop", (intake, proof, party) -> {
					paper.stopAll(party);
					paper.active(party);
				},
				"recheck", (intake, proof, party) -> paper.recheck(party, Instant.now()),
				"no phone", (intake, proof, party) -> {
					paper.recheck(party, Instant.now());
					paper.phone(party, null);
				}));
		for (Map.Entry<String, Change> change : changes.entrySet()) {
			Attempt before = ready("Paper Gone");
			String lead = before.leadId();
			change.getValue().on(intakeId(lead), proofInForce(lead), partyOf(lead));

			Result answer = completion(new Attempt(before.passed(), versionOf(sale, lead), before.hash()));

			assertEquals(409, answer.status(), change.getKey() + " " + answer.rawBody());
			assertEquals("OWNER_PROOF_REQUIRED", answer.body().path("code").asString(), change.getKey());
			assertNull(intakeRow(lead).get("proof_id"), change.getKey());
			assertNull(intakeRow(lead).get("result_property_id"), change.getKey());
		}
	}

	@Test
	void complete_formerAssignee_404() throws Exception {
		Attempt attempt = ready("Paper Former");

		fixture.checklists().reassign(leader, attempt.leadId(), otherSale);

		assertNotCompleted(404, "NOT_FOUND", attempt);
		Passed passed = attempt.passed();
		String hash = preview(otherSale, passed.leadId()).body().path("previewHash").asString();
		assertEquals(200, complete(otherSale, passed.leadId(), attempt.version(), hash).status());
	}

	// ==================== duplicates (spec 4.10) ====================

	@Test
	void complete_accountAndRecord_openOneCase() throws Exception {
		String address = unique("Paper Duplicate");
		Attempt attempt = ready(house(address), recordPhone());
		String lead = attempt.leadId();
		accountHome(address);

		assertRefused(409, "INTAKE_DUPLICATE_CHECK", completion(attempt));

		assertEquals("CASE_OPEN", blockOk(sale, lead).path("status").asString());
		assertEquals(1, casesOf(lead));
		assertEquals(1, propertiesAt(address), "the account's home alone");
		String caseId = jdbc.queryForObject("select id from inventory_duplicate_cases where intake_id = ?", String.class, intakeId(lead));
		JsonNode matches = api.get(admin, CASES + "/" + caseId).body().path("candidate").path("ownerMatches");
		assertTrue(matches.isBoolean() && !matches.asBoolean(), matches.toString());

		jdbc.update("update inventory_duplicate_cases set status = 'DECIDED', outcome = 'SAME_ASSET', basis = 'Checked both files',"
				+ " decided_by_user_id = ?, decided_at = ?, version = version + 1 where id = ?", admin.userId(),
				Timestamp.from(Instant.now()), caseId);
		assertEquals("WAITING", blockOk(sale, lead).path("caseState").asString());
		assertRefused(409, "INTAKE_STATE", complete(sale, lead, versionOf(sale, lead), attempt.hash()));
		assertNull(intakeRow(lead).get("proof_id"));
	}

	/** Paper that nobody checked competes with nobody; once accepted it meets what was completed meanwhile. */
	@Test
	void uncheckedPaper_opensNoCase() throws Exception {
		String address = unique("Paper Unchecked");
		Attempt before = ready(house(address), recordPhone());
		String lead = before.leadId();
		String party = partyOf(lead);
		paperOwners().waiting(intakeId(lead), party);
		Passed rival = house(address);

		onAccountPath(() -> createdHouse(rival, owner()));

		assertEquals(0, casesOf(lead));
		assertEquals(0, casesOf(rival.leadId()));

		paperOwners().accepted(intakeId(lead), party, Instant.now().minusSeconds(60));
		assertRefused(409, "INTAKE_DUPLICATE_CHECK", completion(attempt(before.passed())));

		assertEquals(1, casesOf(lead));
	}
}
