package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/** Who asked for a landlord, and which record it was (property-create paper-owner spec 9.2, and 9.1: no mail). Needs Docker. */
class LandlordAccessLogApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Nhật Ký";
	private static final String TRIED = "LANDLORD_CONTACT_TRIED";

	@Override
	String phonePrefix() {
		return "0845";
	}

	private List<Map<String, Object>> rows(String leadId, String action) {
		return jdbc.queryForList("select user_id, intake_id, party_id from inventory_access_logs where lead_id = ? and action = ?"
				+ " order by accessed_at, id", leadId, action);
	}

	@Test
	void landlord_eachRead_oneRowWithTheRecord() throws Exception {
		Passed passed = selectedHouse("Log Read");
		String lead = passed.leadId();
		landlordOk(sale, lead);
		assertEquals(1, rows(lead, "LANDLORD_READ").size());
		assertNull(rows(lead, "LANDLORD_READ").getFirst().get("party_id"), "nothing was recorded");

		recorded(lead, NAME, recordPhone());
		Object record = evidenceInForce(lead).get("party_id");
		landlordOk(sale, lead);
		landlordOk(manager, lead);
		landlordOk(sale, lead);

		List<Map<String, Object>> rows = rows(lead, "LANDLORD_READ");
		assertEquals(4, rows.size());
		assertEquals(List.of(sale.userId(), manager.userId(), sale.userId()),
				rows.subList(1, 4).stream().map(row -> row.get("user_id")).toList());
		for (Map<String, Object> row : rows.subList(1, 4)) {
			assertEquals(record, row.get("party_id"));
			assertEquals(intakeId(lead), row.get("intake_id"));
		}

		assertEquals(404, landlord(otherSale, lead).status());
		blockOk(sale, lead);
		assertEquals(4, rows(lead, "LANDLORD_READ").size(), "a refused read and the block write none");
	}

	private void assertOneRow(TestUser reader, String leadId, Object record, String action) {
		assertEquals(List.of(new TreeMap<>(Map.of("user_id", reader.userId(), "intake_id", intakeId(leadId), "party_id", record))),
				rows(leadId, action).stream().map(TreeMap::new).toList());
	}

	/** Each read of the context, with the record it showed, and nothing else. */
	@Test
	void context_oneRowWithTheRecord() throws Exception {
		String lead = selectedHouse("Log Context").leadId();
		recorded(lead, NAME, recordPhone());

		checkContextOk(manager, lead);

		assertOneRow(manager, lead, partyOf(lead), READ);
		checkContextOk(manager, lead);
		assertEquals(2, rows(lead, READ).size());
		assertEquals(0, rows(lead, "LANDLORD_READ").size());
	}

	/** The preview shows a landlord's name, so its row names the record; an account's preview names none. */
	@Test
	void preview_paper_oneRowWithTheRecord() throws Exception {
		Passed paper = house(unique("Log Preview"));
		String lead = paper.leadId();
		acceptedEvidence(paper, NAME, recordPhone());
		readyToComplete(paper);
		assertEquals(0, rows(lead, "PREVIEW").size());

		previewOk(lead);

		assertOneRow(sale, lead, partyOf(lead), "PREVIEW");

		Passed account = selectedHouse("Log Preview Account");
		onAccountPath(() -> {
			checked(account, owner());
			readyToComplete(account);
			return previewOk(account.leadId());
		});
		List<Map<String, Object>> rows = rows(account.leadId(), "PREVIEW");
		assertEquals(1, rows.size());
		assertNull(rows.getFirst().get("party_id"));
	}

	/** A manager reads the record of accepted evidence, which is not that of what waits by now. */
	@Test
	void managerRead_oneRowWithTheRecord() throws Exception {
		String lead = selectedHouse("Log Manager").leadId();
		String record = paperOwners().record(recordPhone());
		String proof = paperOwners().accepted(intakeId(lead), record, Instant.now().minusSeconds(7200));
		paperOwners().withdraw(proof, Instant.now());
		recorded(lead, NAME, recordPhone());

		landlordOk(manager, lead);

		assertOneRow(manager, lead, record, "LANDLORD_READ");
	}

	/** With what the landlord stopped before: more to read, and still one row. */
	@Test
	void managerRead_withStops_oneRow() throws Exception {
		Passed passed = house(unique("Log Manager Stops"));
		String lead = passed.leadId();
		completedOnPaper(passed, NAME, recordPhone());
		String record = partyOf(lead);
		homeWithdrawn(sale, lead);
		everyHomeStopped(manager, lead, (String) intakeRow(lead).get("proof_id"));

		JsonNode managed = landlordOk(manager, lead).path("managed");

		assertEquals(1, managed.path("stops").path("total").asInt(), managed.toString());
		assertEquals(1, managed.path("withdrawals").path("total").asInt(), managed.toString());
		assertOneRow(manager, lead, record, "LANDLORD_READ");
	}

	/** Neither what a landlord takes back nor what was taken back before names them, so none of it is a read of their data. */
	@Test
	void withdrawals_noAccessLogRow() throws Exception {
		Passed passed = house(unique("Log Withdrawal"));
		String lead = passed.leadId();
		completedOnPaper(passed, NAME, recordPhone());
		String proof = (String) intakeRow(lead).get("proof_id");
		Map<String, Object> everything = landlordStop(proof, versionOf(sale, lead));
		int before = count("select count(*) from inventory_access_logs");

		Map<String, Object> home = withdrawal(withdrawalsOk(sale, lead).path("version").asLong());
		assertRefused(404, "NOT_FOUND", withdrawLandlord(otherSale, lead, home));
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", withdrawLandlord(sale, lead, everything));
		assertRefused(409, "AFFECTED_PROPERTIES_CHANGED", withdrawLandlord(manager, lead, with(everything, "affectedProperties", 9)));
		SurveyApiTestSupport.ok(withdrawLandlord(sale, lead, home));
		SurveyApiTestSupport.ok(withdrawLandlord(manager, lead,
				landlordStop(proof, withdrawalsOk(manager, lead).path("version").asLong())));

		assertEquals(before, count("select count(*) from inventory_access_logs"));
	}

	/** Somebody who may not check tries one path after the other: one row, whatever they tried. */
	@Test
	void deniedCheck_oneRowPerHour() throws Exception {
		String lead = selectedHouse("Log Denied").leadId();
		recorded(lead, NAME, recordPhone());
		TestUser worker = staff("Log Worker", "SALES_MANAGER");
		workedOn(lead, worker);

		for (CheckCall path : checkPaths().values()) {
			assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", path.send(worker, lead, proofInForce(lead)));
		}

		assertOneRow(worker, lead, partyOf(lead), DENIED);
		jdbc.update("update inventory_access_logs set accessed_at = accessed_at - interval '61 minutes' where lead_id = ?", lead);
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", checkContext(worker, lead));
		assertEquals(2, rows(lead, DENIED).size());
	}

	/** The attempt is stored before anything about the number is asked, so it cannot say more. */
	@Test
	void evidence_attemptRow_hasNoRecord() throws Exception {
		Passed passed = selectedHouse("Log Attempt");
		String known = recordPhone();
		paperOwners().record(known);

		recorded(passed.leadId(), NAME, known);

		List<Map<String, Object>> rows = rows(passed.leadId(), "LANDLORD_EVIDENCE_TRIED");
		assertEquals(1, rows.size());
		assertEquals(sale.userId(), rows.getFirst().get("user_id"));
		assertNull(rows.getFirst().get("intake_id"));
		assertNull(rows.getFirst().get("party_id"));
	}

	/** Also when a record has that phone: the row of a refused number names nobody. */
	@Test
	void refusedPhone_rowHasNoRecord() throws Exception {
		Passed passed = selectedHouse("Log Refused");
		String phone = recordPhone();
		paperOwners().record(phone);
		TestUser employee = staff("Log Employee", "SALE");
		jdbc.update("update users set phone_key = ? where id = ?", phone, employee.userId());

		SurveyApiTestSupport.assertError(record(passed.leadId(), NAME, phone), 400, "LANDLORD_CONTACT_NOT_ACCEPTED", "phone");

		List<Map<String, Object>> rows = rows(passed.leadId(), "LANDLORD_PHONE_REFUSED");
		assertEquals(1, rows.size());
		assertEquals(intakeId(passed.leadId()), rows.getFirst().get("intake_id"));
		assertNull(rows.getFirst().get("party_id"));
	}

	/** The record of the lead's result, never the one that has the typed number. */
	@Test
	void otherLandlord_rowNamesTheResultsRecord() throws Exception {
		Passed passed = house(unique("Log Other Landlord"));
		onAccountPath(() -> createdHouse(passed, owner()));
		String record = paperOwners().record(recordPhone());
		String proof = paperOwners().paperResult(passed.leadId(), record, Instant.now().minusSeconds(3600));
		paperOwners().withdraw(proof, Instant.now());
		String known = recordPhone();
		paperOwners().record(known);

		assertRefused(409, "LANDLORD_NOT_OF_RESULT", record(passed.leadId(), NAME, known));

		List<Map<String, Object>> rows = rows(passed.leadId(), "LANDLORD_NOT_OF_RESULT");
		assertEquals(1, rows.size());
		assertEquals(record, rows.getFirst().get("party_id"));
	}

	private List<Object> recordsOfRows(String leadId, String action) {
		return rows(leadId, action).stream().map(row -> row.get("party_id")).toList();
	}

	/**
	 * What each command about a contact leaves: the counted attempt without a record, a refusal that says why, and one read of
	 * the record that the answer shows. A typed number names no record, for the row would say whose it is.
	 */
	@Test
	void contactCommands_eachActionOneRow() throws Exception {
		String lead = selectedHouse("Log Contact").leadId();
		String phone = recordPhone();
		String record = paperOwners().record(phone);
		String proof = paperOwners().accepted(intakeId(lead), record, Instant.now().minusSeconds(3600));
		leadPhone(lead, phone);
		String holder = recordPhone();
		paperOwners().record(holder);
		String staffPhone = recordPhone();
		becomesStaffPhone(staffPhone);
		TestUser worker = staff("Log Contact Worker", "SALES_MANAGER");
		workedOn(lead, worker);

		assertRefused(409, "LANDLORD_NUMBER_TAKEN", changeContact(admin, lead, contact(proof, null, holder)));
		assertRefused(400, "LANDLORD_CONTACT_NOT_ACCEPTED", changeContact(admin, lead, contact(proof, null, staffPhone)));
		assertOneRow(admin, lead, record, "LANDLORD_NUMBER_TAKEN");
		assertEquals(Arrays.asList((Object) null), recordsOfRows(lead, "LANDLORD_PHONE_REFUSED"));
		assertEquals(Arrays.asList(null, null), recordsOfRows(lead, TRIED));
		assertEquals(0, rows(lead, "LANDLORD_READ").size());

		contactChanged(admin, lead, null, recordPhone());
		assertEquals(3, rows(lead, TRIED).size());
		assertOneRow(admin, lead, record, "LANDLORD_READ");

		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", checkContact(worker, lead, contactCheck(proof, "NEW_CONTACT")));
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", restoreLeadPhone(worker, lead, leadPhoneRestoration(proof)));
		assertOneRow(worker, lead, record, DENIED);
		ports.staffContact(LandlordTestPorts.Mode.LEAVES_OUT);
		for (int twice = 0; twice < 2; twice++) {
			assertRefused(400, "LANDLORD_CONTACT_NOT_ACCEPTED", checkContact(manager, lead, contactCheck(proof, "NEW_CONTACT")));
		}
		ports.staffContact(LandlordTestPorts.Mode.REAL);
		assertEquals(Arrays.asList(null, record), recordsOfRows(lead, "LANDLORD_PHONE_REFUSED"));

		contactRechecked(manager, lead, "NEW_CONTACT");
		leadPhone(lead, (String) party(record).get("phone"));
		phoneReleased(admin, lead);
		SurveyApiTestSupport.ok(restoreLeadPhone(manager, lead, leadPhoneRestoration(proof)));
		assertEquals(List.of(admin.userId(), manager.userId(), admin.userId(), manager.userId()),
				rows(lead, "LANDLORD_READ").stream().map(row -> row.get("user_id")).toList());
		assertEquals(Set.of(record), Set.copyOf(recordsOfRows(lead, "LANDLORD_READ")));
		assertEquals(4, rows(lead, TRIED).size(), "a check and a number taken back count for no limit");
		assertEquals(1, rows(lead, "LANDLORD_NUMBER_TAKEN").size());
		assertEquals(1, rows(lead, DENIED).size());
	}

	/** BR-27, BR-31: a landlord on paper gets no message, and nobody else does either. */
	@Test
	void paperCommands_writeNoMail() throws Exception {
		Passed passed = selectedHouse("Log No Mail");
		int mails = count("select count(*) from auth_email_notifications");

		recorded(passed.leadId(), NAME, recordPhone());
		recorded(passed.leadId(), NAME, recordPhone());
		landlordOk(sale, passed.leadId());
		assertRefused(409, "CONCURRENT_MODIFICATION", record(sale, passed.leadId(), evidence(NAME, recordPhone(), 99L)));

		assertEquals(mails, count("select count(*) from auth_email_notifications"));
	}
}
