package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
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
	private static final List<String> CHECKS = List.of("landlord_records", "paper_proofs", "properties_without_user_owner",
			"withdrawal_notices_unsent", "completed_on_paper_not_accepted", "properties_without_a_known_owner",
			"completed_with_another_owner", "evidence_in_force_on_discarded_record",
			"evidence_with_more_stops_than_its_record", "deleted_staff_accounts_with_a_role", "landlord_phone_held_and_pending");
	/** The migrated database every test database is copied from; it holds no row of a test. */
	private static final String MIGRATED = "sunvibe_template";
	private static final String EMPTY = "landlord_path_empty";
	private static final long NOTICE = 99_000_000_000_848L;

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

	/** The value of each check, in the order printed; each line is check, value and what is expected. */
	private Map<String, Integer> counts(String databaseName) throws Exception {
		assertTrue(Files.isRegularFile(SCRIPT), "script missing: " + SCRIPT.toAbsolutePath().normalize());
		String copy = "/tmp/" + SCRIPT.getFileName();
		database.container().copyFileToContainer(MountableFile.forHostPath(SCRIPT), copy);
		String output = inContainer("psql", "-X", "-U", database.container().getUsername(), "-d", databaseName, "-f", copy)
				.getStdout();
		Map<String, Integer> counts = new LinkedHashMap<>();
		for (String line : output.lines().toList()) {
			String[] fields = line.split("\\|", -1);
			assertEquals(3, fields.length, line);
			assertFalse(fields[2].isBlank(), line);
			counts.put(fields[0], Integer.valueOf(fields[1]));
		}
		assertEquals(CHECKS, List.copyOf(counts.keySet()));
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

	private interface Step {
		void run() throws Exception;
	}

	/** The step moves these lines by one and leaves every other as it was. */
	private void assertMoves(List<String> checks, Step step) throws Exception {
		Map<String, Integer> expected = new LinkedHashMap<>(counts(database.name()));
		checks.forEach(check -> expected.merge(check, 1, Integer::sum));

		step.run();

		assertEquals(expected, counts(database.name()));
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
