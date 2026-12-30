package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.utility.MountableFile;

import vn.sunvibe.PostgresContainerConfig.PostgresTestDatabase;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;

/**
 * The counts of the runbook (sections C2 to C4) that say whether an older server may start again and whether the rows of the
 * paper path hold together (property-create paper-owner spec 13.2, 13.3), run as written with psql. Needs Docker.
 */
class LandlordPathStatusScriptPostgresTest extends LandlordApiTestBase {

	private static final Path SCRIPT = Path.of("..", "scripts", "ops", "landlord-path-status.sql");
	/** What a number above 0 of the leads that were tried in vain sends its reader to. */
	private static final Path LEADS_TRIED = Path.of("..", "scripts", "ops", "leads-tried-after-a-yes.sql");
	private static final String TRIED = "leads_tried_after_a_yes_45_days";
	private static final String ANSWERS = "old_confirmation_answers_by_month_";
	private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
	private static final List<String> CHECKS = List.of("landlord_records", "paper_proofs", "properties_without_user_owner",
			"withdrawal_notices_unsent", "completed_on_paper_not_accepted", "properties_without_a_known_owner",
			"completed_with_another_owner", "evidence_in_force_on_discarded_record",
			"evidence_with_more_stops_than_its_record", "deleted_staff_accounts_with_a_role", "landlord_phone_held_and_pending",
			"forgotten_with_a_value", "corrected_not_voided", "typed_value_alone", "verified_owner_of_a_record_in_recheck",
			"stops_without_their_history_row", "unused_records_not_discarded", "contact_kept_over_31_days",
			"live_evidence_without_its_phone", "accepted_call_before_a_decline", TRIED, "constraints_not_validated",
			"rows_properties", "rows_property_ownerships", "rows_inventory_owner_proofs", "rows_inventory_access_logs",
			ANSWERS + "agreed", ANSWERS + "not_agreed", ANSWERS + "in_doubt");
	/** The lines that only say how large a table is: nearly every row of a test moves one. */
	private static final String SIZE = "rows_";
	private static final String KEPT = "contact_kept_over_31_days";
	/** Around the 31 days, by more than two clocks can differ. */
	private static final Duration TOO_LONG = Duration.ofDays(31).plusMinutes(5);
	private static final Duration NOT_YET = Duration.ofDays(31).minusMinutes(5);
	/** Around the 45 days in which a try after a yes counts. */
	private static final Duration TRY_COUNTS = Duration.ofDays(44);
	private static final Duration TRY_TOO_OLD = Duration.ofDays(46);
	/** The migrated database every test database is copied from; it holds no row of a test. */
	private static final String MIGRATED = "sunvibe_template";
	private static final String EMPTY = "landlord_path_empty";
	private static final long NOTICE = 99_000_000_000_848L;
	/** What a constraint refuses, once the database has it, a line counts before that. */
	private static final String CONSTRAINTS = "select conrelid::regclass::text as of_table, conname, pg_get_constraintdef(oid) as"
			+ " definition from pg_constraint where conname in ('chk_landlord_parties_forgotten_empty',"
			+ " 'chk_inventory_owner_proofs_corrected_voided', 'chk_inventory_owner_proofs_typed_pair')";
	/** Lately, because a line counts what is kept too long. */
	private static final String AT = ago(Duration.ofHours(1));

	@Autowired
	private PostgresTestDatabase database;

	@Override
	String phonePrefix() {
		return "0848";
	}

	private ExecResult inContainer(String... command) throws Exception {
		ExecResult result = database.container().execInContainer(command);
		assertEquals(0, result.getExitCode(), result.getStderr());
		return result;
	}

	/** The lines that this script prints, each as its fields. */
	private List<String[]> printed(Path script, String databaseName) throws Exception {
		assertTrue(Files.isRegularFile(script), "script missing: " + script.toAbsolutePath().normalize());
		String copy = "/tmp/" + script.getFileName();
		database.container().copyFileToContainer(MountableFile.forHostPath(script), copy);
		return inContainer("psql", "-X", "-U", database.container().getUsername(), "-d", databaseName, "-f", copy).getStdout()
				.lines().map(line -> line.split("\\|", -1)).toList();
	}

	/** The value of each check, in the order printed; each line is check, value and what is expected. */
	private Map<String, Integer> counts(String databaseName) throws Exception {
		return counts(databaseName, CHECKS);
	}

	private Map<String, Integer> counts(String databaseName, List<String> checks) throws Exception {
		Map<String, Integer> counts = new LinkedHashMap<>();
		for (String[] fields : printed(SCRIPT, databaseName)) {
			String line = String.join("|", fields);
			assertEquals(3, fields.length, line);
			assertFalse(fields[2].isBlank(), line);
			counts.put(fields[0], Integer.valueOf(fields[1]));
		}
		assertEquals(checks, List.copyOf(counts.keySet()));
		return counts;
	}

	@Test
	void script_emptyDatabase_allZero() throws Exception {
		String user = database.container().getUsername();
		inContainer("createdb", "-U", user, "-T", MIGRATED, EMPTY);
		try {
			assertEquals(List.of(0), counts(EMPTY).values().stream().distinct().toList());
		} finally {
			inContainer("dropdb", "-U", user, EMPTY);
		}
	}

	/** The runbook runs it before a start as well, on a database that does not have the table of the answers yet. */
	@Test
	void script_beforeTheTableOfTheAnswers_countsTheRest() throws Exception {
		String user = database.container().getUsername();
		String older = EMPTY + "_older";
		inContainer("createdb", "-U", user, "-T", MIGRATED, older);
		try {
			inContainer("psql", "-X", "-U", user, "-d", older, "-c", "drop table inventory_old_confirmation_answers");

			Map<String, Integer> counts = counts(older, CHECKS.stream().filter(check -> !check.startsWith(ANSWERS)).toList());

			assertEquals(List.of(0), counts.values().stream().distinct().toList());
		} finally {
			inContainer("dropdb", "-U", user, older);
		}
	}

	private interface Step {
		void run() throws Exception;
	}

	/** The step moves these lines by one and leaves every other as it was. */
	private void assertMoves(List<String> checks, Step step) throws Exception {
		Map<String, Integer> expected = countsOfCases();
		checks.forEach(check -> expected.merge(check, 1, Integer::sum));

		step.run();

		assertEquals(expected, countsOfCases());
	}

	private Map<String, Integer> countsOfCases() throws Exception {
		Map<String, Integer> counts = counts(database.name());
		counts.keySet().removeIf(check -> check.startsWith(SIZE));
		return counts;
	}

	/** A time of this JVM, as SQL reads it. */
	private static String ago(Duration time) {
		return "'" + Instant.now().minus(time) + "'";
	}

	@Test
	void script_countsEachRow() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed open = selectedHouse("Status Open");
		Passed result = house(unique("Status Result"));
		onAccountPath(() -> createdHouse(result, owner()));
		Timestamp now = Timestamp.from(Instant.now());
		String phone = recordPhone();
		String[] record = new String[1];
		String[] proof = new String[2];

		assertMoves(List.of("landlord_records"), () -> record[0] = paper.record(phone));
		assertMoves(List.of("paper_proofs"), () -> proof[0] = paper.waiting(intakeId(open.leadId()), record[0]));
		assertMoves(List.of("paper_proofs", "properties_without_user_owner"),
				() -> proof[1] = paper.paperResult(result.leadId(), record[0], Instant.now().minusSeconds(3600)));
		countsOwnersOfHomes((String) intakeRow(result.leadId()).get("result_property_id"), record[0]);
		assertMoves(List.of("completed_on_paper_not_accepted"), () -> paper.cancel(proof[1], Instant.now()));
		assertMoves(List.of("evidence_with_more_stops_than_its_record"),
				() -> jdbc.update("update inventory_owner_proofs set party_stops = 1 where id = ?", proof[0]));
		assertMoves(List.of("evidence_in_force_on_discarded_record"), () -> jdbc.update("update landlord_parties set checked_at ="
				+ " null, discarded_at = ? where id = ?", now, record[0]));

		assertMoves(List.of("landlord_records"), () -> record[0] = paper.record(phone));
		String waiting = paper.record(recordPhone());
		assertMoves(List.of("landlord_phone_held_and_pending"), () -> jdbc.update("update landlord_parties set recheck_since = ?,"
				+ " pending_phone = ?, pending_phone_by_user_id = ? where id = ?", now, phone, sale.userId(), waiting));

		TestUser left = staff("Status Left", "SALE");
		TestUser customer = survey.user("Status Customer", "CUSTOMER");
		assertMoves(List.of("deleted_staff_accounts_with_a_role"), () -> {
			for (TestUser user : List.of(left, customer)) {
				jdbc.update("update users set deleted_at = ? where id = ?", now, user.userId());
			}
		});
		assertMoves(List.of("withdrawal_notices_unsent"), () -> {
			notice(NOTICE, "OWNER_WITHDRAWAL_RECORDED");
			notice(NOTICE + 1, "OWNER_WITHDRAWN");
		});
		jdbc.update("delete from auth_email_notifications where id in (?, ?)", NOTICE, NOTICE + 1);
	}

	/** These values of the row move this line by one, and those bring it back. */
	private void assertCounted(String check, String row, String wrong, String right) throws Exception {
		Map<String, Integer> before = countsOfCases();
		assertMoves(List.of(check), () -> jdbc.update(row.formatted(wrong)));
		jdbc.update(row.formatted(right));
		assertEquals(before, countsOfCases());
	}

	/** The constraints that refuse such rows are away while one stands. */
	@Test
	void script_countsWhatAConstraintRefuses() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String landlord = paper.record(recordPhone());
		String proof = "update inventory_owner_proofs set %s where id = '";
		String corrected = proof + paper.accepted(intakeId(selectedHouse("Status Corrected").leadId()), landlord,
				Instant.now().minusSeconds(3600)) + "'";
		String typedProof = paper.waiting(intakeId(selectedHouse("Status Typed").leadId()), landlord);
		Map<String, Object> typedValues = proofRow(typedProof);
		String typed = proof + typedProof + "'";
		String forgotten = "update landlord_parties set %s where id = '" + paper.record(recordPhone()) + "'";
		String empty = "forgotten_at = " + AT + ", full_name = null, phone = null, pending_name = null, pending_phone = null";
		String ended = "voided_at = " + AT;
		List<Map<String, Object>> constraints = jdbc.queryForList(CONSTRAINTS);
		constraints.forEach(one -> jdbc.execute("alter table " + one.get("of_table") + " drop constraint " + one.get("conname")));
		try {
			assertMoves(List.of(), () -> jdbc.update(forgotten.formatted(empty + ", recheck_since = " + AT
					+ ", pending_name_by_user_id = created_by_user_id, pending_phone_by_user_id = created_by_user_id")));
			for (String name : List.of("full_name", "pending_name")) {
				assertCounted("forgotten_with_a_value", forgotten, name + " = 'Somebody'", empty);
			}
			for (String phone : List.of("phone", "pending_phone")) {
				assertCounted("forgotten_with_a_value", forgotten, phone + " = '" + recordPhone() + "'", empty);
			}
			assertCounted("corrected_not_voided", corrected, "corrected_at = " + AT, ended);
			jdbc.update(typed.formatted(ended));
			for (String value : List.of("name_on_document", "typed_phone")) {
				assertCounted("typed_value_alone", typed, value + " = null", value + " = '" + typedValues.get(value) + "'");
			}
			assertMoves(List.of(), () -> jdbc.update(typed.formatted("name_on_document = null, typed_phone = null")));
		} finally {
			jdbc.update(forgotten.formatted(empty));
			jdbc.update(corrected.formatted(ended));
			jdbc.update(typed.formatted(ended + ", name_on_document = null, typed_phone = null"));
			constraints.forEach(one -> jdbc.execute("alter table " + one.get("of_table") + " add constraint " + one.get("conname")
					+ " " + one.get("definition")));
		}
	}

	@Test
	void status_eachNewLine_countsItsCase() throws Exception {
		countsVerifiedOwnerInRecheck();
		countsStopsWithoutTheirRow();
		countsUnusedRecords();
		countsRecordsKeptTooLong();
		countsEvidenceKeptTooLong();
		countsLiveEvidenceWithoutItsPhone();
		countsCallsBeforeADecline();
		countsAnswersOfLastMonth();
		countsLeadsTriedAfterAYes();
		for (String table : List.of("landlord_parties", "inventory_owner_proofs", "property_ownerships", "properties")) {
			assertCounted("constraints_not_validated", "alter table " + table + " %s",
					"add constraint chk_of_this_test check (true) not valid", "drop constraint chk_of_this_test");
		}
		jdbc.update("insert into inventory_access_logs (id, user_id, lead_id, action, accessed_at) values (?, ?, ?, 'STATUS_TEST', ?)",
				NOTICE, sale.userId(), ids.generateId(), Timestamp.from(Instant.now()));
		for (String check : CHECKS.stream().filter(name -> name.startsWith(SIZE)).toList()) {
			int rows = count("select count(*) from " + check.substring(SIZE.length()));
			assertTrue(rows > 0, check);
			assertEquals(rows, counts(database.name()).get(check), check);
		}
	}

	private static String ofRecord(String record) {
		return "update landlord_parties set %s where id = '" + record + "'";
	}

	private static String ofProof(String proof) {
		return "update inventory_owner_proofs set %s where id = '" + proof + "'";
	}

	private void countsVerifiedOwnerInRecheck() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed passed = house(unique("Status Recheck"));
		onAccountPath(() -> createdHouse(passed, owner()));
		String record = paper.record(recordPhone());
		paper.paperResult(passed.leadId(), record, Instant.now().minusSeconds(3600));
		String check = "verified_owner_of_a_record_in_recheck";
		assertCounted(check, ofRecord(record), "recheck_since = " + AT, "recheck_since = null");

		jdbc.update("update property_ownerships set verification_state = 'UNVERIFIED' where party_id = ?", record);
		paper.recheck(record, Instant.now());
		String ownerRow = "update property_ownerships set %s where party_id = '" + record + "'";
		assertCounted(check, ownerRow, "verification_state = 'VERIFIED'", "verification_state = 'UNVERIFIED'");
		assertMoves(List.of("properties_without_a_known_owner", "completed_with_another_owner"), () -> jdbc.update(ownerRow
				.formatted("verification_state = 'VERIFIED', valid_from = '2026-01-01', valid_to = '" + today().minusDays(1) + "'")));
		jdbc.update(ownerRow.formatted("verification_state = 'UNVERIFIED', valid_to = null"));
	}

	private void countsStopsWithoutTheirRow() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String lead = selectedHouse("Status Stops").leadId();
		String record = paper.record(recordPhone());
		assertMoves(List.of(), () -> {
			paper.stopAll(record, lead, Instant.now().minusSeconds(60));
			paper.stopAll(record, lead, Instant.now());
		});
		assertMoves(List.of("stops_without_their_history_row"), () -> paper.stopAll(record));
		jdbc.update(ofRecord(record).formatted("stops = 2"));
	}

	/** Used is one with a verified contact, a recheck that is due, or an acceptance that was not cancelled. */
	private void countsUnusedRecords() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String check = "unused_records_not_discarded";
		String intake = intakeId(selectedHouse("Status Unused").leadId());
		String record = paper.record(recordPhone());
		String row = ofRecord(record);
		assertCounted(check, row, "checked_at = null", "checked_at = " + AT);
		jdbc.update(row.formatted("checked_at = null, recheck_since = " + AT));
		assertCounted(check, row, "recheck_since = null", "recheck_since = " + AT);
		jdbc.update(row.formatted("recheck_since = null, discarded_at = " + AT));
		assertCounted(check, row, "discarded_at = null", "discarded_at = " + AT);

		jdbc.update(row.formatted("discarded_at = null"));
		String proof = paper.waiting(intake, record);
		assertCounted(check, ofProof(proof), "voided_at = " + AT, "voided_at = null");
		String accepted = paper.accepted(intake, record, Instant.now().minusSeconds(3600));
		assertMoves(List.of(), () -> paper.withdraw(accepted, Instant.now()));
		assertMoves(List.of(check), () -> paper.cancel(accepted, Instant.now()));
		jdbc.update(row.formatted("checked_at = " + AT));
	}

	private void countsRecordsKeptTooLong() throws Exception {
		String row = ofRecord(paperOwners().record(recordPhone()));
		jdbc.update(row.formatted("checked_at = null, discarded_at = " + ago(NOT_YET)));
		assertCounted(KEPT, row, "discarded_at = " + ago(TOO_LONG), "discarded_at = " + ago(NOT_YET));
		assertCounted(KEPT, row, "phone = null, discarded_at = " + ago(TOO_LONG), "discarded_at = " + ago(NOT_YET));
		assertMoves(List.of(), () -> jdbc.update(row.formatted("discarded_at = " + ago(TOO_LONG) + ", forgotten_at = " + AT
				+ ", full_name = null, phone = null")));
	}

	/** What counts is the earliest end: a withdrawal, a void, or the landlord's stop that came next after the evidence. */
	private void countsEvidenceKeptTooLong() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String lead = selectedHouse("Status Kept").leadId();
		String record = paper.record(recordPhone());
		String proof = ofProof(paper.waiting(intakeId(lead), record));
		for (String end : List.of("withdrawn_at", "voided_at")) {
			assertCounted(KEPT, proof, end + " = " + ago(TOO_LONG), end + " = null");
			assertMoves(List.of(), () -> jdbc.update(proof.formatted(end + " = " + ago(NOT_YET))));
			String other = "voided_at".equals(end) ? "withdrawn_at" : "voided_at";
			assertCounted(KEPT, proof, other + " = " + ago(TOO_LONG), other + " = null");
			jdbc.update(proof.formatted(end + " = null"));
		}

		assertMoves(List.of(KEPT), () -> paper.stopAll(record, lead, Instant.now().minus(TOO_LONG)));
		assertMoves(List.of(), () -> jdbc.update(proof.formatted("voided_at = " + AT)));
		Map<String, Integer> counted = countsOfCases();
		counted.merge(KEPT, -1, Integer::sum);
		jdbc.update(proof.formatted("voided_at = null, party_stops = 1"));
		assertEquals(counted, countsOfCases());
		assertMoves(List.of(), () -> paper.stopAll(record, lead, Instant.now().minus(NOT_YET)));
		assertCounted(KEPT, proof, "party_stops = 0", "party_stops = 1");
		assertMoves(List.of(), () -> jdbc.update(proof.formatted("party_stops = 0, name_on_document = null, typed_phone = null,"
				+ " typed_cleared_at = " + AT)));
	}

	private void countsLiveEvidenceWithoutItsPhone() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String lead = selectedHouse("Status Cleared").leadId();
		String record = paper.record(recordPhone());
		String proof = ofProof(paper.waiting(intakeId(lead), record));
		String cleared = "name_on_document = null, typed_phone = null, typed_cleared_at = " + AT;
		assertCounted("live_evidence_without_its_phone", proof, cleared,
				"name_on_document = 'Record Holder', typed_phone = '+84990000000', typed_cleared_at = null");
		paper.stopAll(record, lead, Instant.now());
		assertMoves(List.of(), () -> jdbc.update(proof.formatted(cleared)));
	}

	private void countsCallsBeforeADecline() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String check = "accepted_call_before_a_decline";
		String intake = intakeId(selectedHouse("Status Declined").leadId());
		String proof = paper.accepted(intake, paper.record(recordPhone()), Instant.now().minusSeconds(3600));
		String request = ids.generateId();
		jdbc.update("insert into inventory_owner_requests (id, intake_id, code_hash, expires_at, created_by_user_id, created_at,"
				+ " declined_at) values (?, ?, 'none', ?, ?, ?, ?)", request, intake, Timestamp.from(Instant.now()), sale.userId(),
				Timestamp.from(Instant.now()), Timestamp.from(Instant.now().minusSeconds(7200)));
		String declined = "update inventory_owner_requests set declined_at = %s where id = '" + request + "'";
		assertCounted(check, declined, ago(Duration.ofMinutes(30)), ago(Duration.ofHours(2)));
		assertMoves(List.of(check), () -> jdbc.update(declined.formatted(ago(Duration.ofMinutes(30)))));
		Map<String, Integer> counted = countsOfCases();
		counted.merge(check, -1, Integer::sum);
		paper.cancel(proof, Instant.now());
		assertEquals(counted, countsOfCases());
	}

	/** One run a month reads each month whole: the one before this month, as the calendar of Vietnam has it. */
	private void countsAnswersOfLastMonth() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String proof = paper.waiting(intakeId(selectedHouse("Status Answers").leadId()), paper.record(recordPhone()));
		LocalDate thisMonth = LocalDate.now(VIETNAM).withDayOfMonth(1);
		Instant end = thisMonth.atStartOfDay(VIETNAM).toInstant();
		Instant start = thisMonth.minusMonths(1).atStartOfDay(VIETNAM).toInstant();
		for (String answer : List.of("AGREED", "NOT_AGREED", "IN_DOUBT")) {
			List<String> line = List.of(ANSWERS + answer.toLowerCase(Locale.ROOT));
			assertMoves(line, () -> paper.oldConfirmations(proof, answer, start));
			assertMoves(line, () -> paper.oldConfirmations(proof, answer, end.minusSeconds(1)));
			assertMoves(List.of(), () -> paper.oldConfirmations(proof, answer, start.minusSeconds(1)));
			assertMoves(List.of(), () -> paper.oldConfirmations(proof, answer, end));
		}
	}

	/** Leads, not tries, and no other event. */
	private void countsLeadsTriedAfterAYes() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String intake = intakeId(selectedHouse("Status Tried").leadId());
		assertMoves(List.of(), () -> paper.triedInVain(intake, Instant.now().minus(TRY_TOO_OLD)));
		assertMoves(List.of(TRIED), () -> paper.triedInVain(intake, Instant.now().minus(TRY_COUNTS)));
		assertMoves(List.of(), () -> paper.triedInVain(intake, Instant.now()));
		String withdrawn = intakeId(selectedHouse("Status Not Tried").leadId());
		assertMoves(List.of(), () -> jdbc.update("insert into inventory_intake_events (intake_id, action, occurred_at) values"
				+ " (?, 'OWNER_WITHDRAWN', ?)", withdrawn, Timestamp.from(Instant.now())));
	}

	/** Its reader hands the list to one ADMIN: a lead, its last try and the last answer, and nobody's id. */
	@Test
	void leadsTried_ids_onlyThose() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Passed tried = selectedHouse("Leads Tried");
		Passed tooOld = selectedHouse("Leads Tried Long Ago");
		Instant yes = Instant.parse("2026-11-20T18:30:00Z");
		Instant lastTry = Instant.now().minus(TRY_COUNTS);
		for (Passed lead : List.of(tried, tooOld)) {
			String proof = paper.waiting(intakeId(lead.leadId()), paper.record(recordPhone()));
			paper.oldConfirmations(proof, "NOT_AGREED", yes.minusSeconds(60));
			paper.oldConfirmations(proof, "AGREED", yes);
			paper.triedInVain(intakeId(lead.leadId()), Instant.now().minus(TRY_TOO_OLD));
		}
		paper.triedInVain(intakeId(tried.leadId()), lastTry.minusSeconds(3600));
		paper.triedInVain(intakeId(tried.leadId()), lastTry);

		List<List<String>> lines = printed(LEADS_TRIED, database.name()).stream().map(List::of).toList();

		assertEquals(List.of(List.of(tried.leadId(), inVietnam(lastTry), "AGREED", "2026-11-21 01:30")),
				lines.stream().filter(line -> List.of(tried.leadId(), tooOld.leadId()).contains(line.getFirst())).toList());
		assertEquals(counts(database.name()).get(TRIED), lines.size());
	}

	private static String inVietnam(Instant time) {
		return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(VIETNAM).format(time);
	}

	/** The owner of a home without an account is its one landlord record whose OWNER row is valid today. */
	private void countsOwnersOfHomes(String home, String record) throws Exception {
		String another = paperOwners().record(recordPhone());
		String set = "update property_ownerships set ";
		String ofHome = " where property_id = '" + home + "'";
		assertMoves(List.of("completed_with_another_owner"), () -> jdbc.update(set + "party_id = ?" + ofHome, another));
		jdbc.update(set + "party_id = ?" + ofHome, record);

		List<String> both = List.of("properties_without_a_known_owner", "completed_with_another_owner");
		assertMoves(both, () -> jdbc.update(set + "relation_type = 'AUTHORIZED_REPRESENTATIVE'" + ofHome));
		jdbc.update(set + "relation_type = 'OWNER'" + ofHome);
		assertMoves(both, () -> jdbc.update(set + "valid_from = ?" + ofHome, today().plusDays(1)));
		// From here the row ends today, and it still names the owner
		jdbc.update(set + "valid_from = ?, valid_to = ?" + ofHome, today(), today());
		Map<String, Integer> counted = counts(database.name());
		// A second row takes the owner away, also when it names the same record
		for (String holder : List.of(another, record)) {
			String second = ids.generateId();
			assertMoves(both, () -> jdbc.update("insert into property_ownerships (id, property_id, party_id, relation_type,"
					+ " verification_state, valid_from, created_at) values (?, ?, ?, 'OWNER', 'VERIFIED', ?, ?)", second, home,
					holder, today(), Timestamp.from(Instant.now())));
			jdbc.update("delete from property_ownerships where id = ?", second);
			assertEquals(counted, counts(database.name()));
		}
	}

	private void notice(long id, String kind) {
		Instant later = Instant.now().plusSeconds(86_400);
		jdbc.update("insert into auth_email_notifications (id, user_id, kind, destination, created_at, next_attempt_at) values"
				+ " (?, ?, ?, 'nobody@example.com', ?, ?)", id, sale.userId(), kind, Timestamp.from(Instant.now()),
				Timestamp.from(later));
	}
}
