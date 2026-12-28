package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.utility.MountableFile;

import vn.sunvibe.PostgresContainerConfig.PostgresTestDatabase;

/** The counts of the runbook, section C2, about the intake (property-create intake spec 9), run as written with psql. Needs Docker. */
class IntakeStatusScriptPostgresTest extends CaseAnswerApiTestBase {

	private static final Path SCRIPT = Path.of("..", "scripts", "ops", "property-intake-status.sql");
	private static final Map<String, String> EXPECTED = new LinkedHashMap<>();
	/** The migrated database every test database is copied from; it holds no row of a test. */
	private static final String MIGRATED = "sunvibe_template";
	private static final String EMPTY = "intake_status_empty";

	static {
		EXPECTED.put("intake_migrations_missing", "STOP unless 0");
		EXPECTED.put("unvalidated_constraints", "STOP unless 0");
		EXPECTED.put("invalid_indexes", "STOP unless 0");
		EXPECTED.put("properties_without_ward_code", "STOP above 10000 (spec 4.10)");
		EXPECTED.put("code_sequence_behind", "STOP unless 0");
		EXPECTED.put("intakes", "above 0: no server older than W21a any more");
		EXPECTED.put("intakes_open", "closed to people while the switch is off");
		EXPECTED.put("cases_open", "information");
		EXPECTED.put("cases_decided", "information");
	}

	@Autowired
	private PostgresTestDatabase database;

	@Override
	String phonePrefix() {
		return "0810";
	}

	private ExecResult inContainer(String... command) throws Exception {
		ExecResult result = database.container().execInContainer(command);
		assertEquals(0, result.getExitCode(), result.getStderr());
		return result;
	}

	/** The value of each check; the lines are the ones above, in their order, each with what is expected of it. */
	private Map<String, Integer> counts(String databaseName) throws Exception {
		assertTrue(Files.isRegularFile(SCRIPT), "script missing: " + SCRIPT.toAbsolutePath().normalize());
		String copy = "/tmp/" + SCRIPT.getFileName();
		database.container().copyFileToContainer(MountableFile.forHostPath(SCRIPT), copy);
		String output = inContainer("psql", "-X", "-U", database.container().getUsername(), "-d", databaseName, "-f", copy)
				.getStdout();
		Map<String, Integer> counts = new LinkedHashMap<>();
		Map<String, String> expected = new LinkedHashMap<>();
		for (String line : output.lines().toList()) {
			String[] fields = line.split("\\|", -1);
			assertEquals(3, fields.length, line);
			counts.put(fields[0], Integer.valueOf(fields[1]));
			expected.put(fields[0], fields[2]);
		}
		assertEquals(List.copyOf(EXPECTED.entrySet()), List.copyOf(expected.entrySet()));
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

	private void assertCases(Map<String, Integer> before, int open, int decided) throws Exception {
		Map<String, Integer> expected = new LinkedHashMap<>(before);
		expected.merge("cases_open", open, Integer::sum);
		expected.merge("cases_decided", decided, Integer::sum);
		assertEquals(expected, counts(database.name()));
	}

	/** A case counts by its stored status; a closed one is in neither line. */
	@Test
	void script_countsTheCasesByStatus() throws Exception {
		Asked first = askedAbout("Script First", home("Script Home"));
		Asked second = askedAbout("Script Second", first.home());
		Map<String, Integer> both = counts(database.name());
		assertTrue(both.get("cases_open") >= 2, both.toString());

		ruledSame(first.caseId(), OTHER);
		assertCases(both, -1, 1);

		jdbc.update("update inventory_duplicate_cases set status = 'CLOSED' where id = ?", second.caseId());
		assertCases(both, -2, 1);
	}
}
