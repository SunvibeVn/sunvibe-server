package vn.sunvibe;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.utility.MountableFile;

import vn.sunvibe.PostgresContainerConfig.PostgresTestDatabase;

/**
 * The fingerprint a restore is compared with (SV-219), run as db-fingerprint.sh runs it, on the migrated schema: every
 * table and sequence has a line, a lost, changed or doubled row changes its table's line, and the order of the rows on disk
 * and the time zone of the session do not.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class DatabaseFingerprintScriptPostgresTest {

	private static final Path SCRIPT = Path.of("..", "scripts", "ops", "test-env", "db-fingerprint.sql");
	private static final String PROBE = "table public.fingerprint_probe ";

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PostgresTestDatabase database;

	@BeforeEach
	void probeTable() {
		jdbc.execute("CREATE TABLE fingerprint_probe (id INT, at TIMESTAMPTZ, amount NUMERIC(15, 2), \"fingerprint row\" TEXT)");
		fill("1, 2, 3");
	}

	@AfterEach
	void dropProbe() {
		jdbc.execute("DROP TABLE fingerprint_probe");
	}

	private void fill(String order) {
		jdbc.execute("TRUNCATE fingerprint_probe");
		for (String id : order.split(", ")) {
			jdbc.update("INSERT INTO fingerprint_probe VALUES (?, '2026-12-22T00:00:00Z', 10.50, NULL)", Integer.valueOf(id));
		}
	}

	@Test
	void everyTableAndSequence_hasOneLine() throws Exception {
		List<String> lines = fingerprint("UTC");

		List<String> tables = jdbc.queryForList("SELECT 'public.' || tablename FROM pg_tables WHERE schemaname = 'public'",
				String.class);
		assertThat(lines.stream().filter(line -> line.startsWith("table ")).map(line -> line.split(" ")[1]))
				.containsExactlyInAnyOrderElementsOf(tables);
		assertThat(lines).anyMatch(line -> line.startsWith("sequence public.property_intake_code_seq "))
				.anyMatch(line -> line.matches("objects index \\d+"))
				.anyMatch(line -> line.matches("objects trigger \\d+"))
				.allMatch(line -> line.matches("table \\S+ \\d+ -?\\d+|sequence \\S+ (\\d+|unused)|objects \\S+ \\d+"));
	}

	@Test
	void sameRows_otherOrderAndTimeZone_sameLine() throws Exception {
		String before = probe("UTC");
		fill("3, 1, 2");

		assertThat(probe("Asia/Ho_Chi_Minh")).isEqualTo(before).startsWith(PROBE + "3 ");
	}

	@Test
	void lostChangedOrDoubledRow_anotherLine() throws Exception {
		String before = probe("UTC");

		jdbc.update("UPDATE fingerprint_probe SET \"fingerprint row\" = '' WHERE id = 2");
		assertThat(probe("UTC")).as("NULL became empty").isNotEqualTo(before);
		fill("1, 2, 2");
		assertThat(probe("UTC")).as("one row twice, another lost").isNotEqualTo(before);
		fill("1, 2");
		assertThat(probe("UTC")).as("one row lost").isNotEqualTo(before);
	}

	private String probe(String timeZone) throws Exception {
		return fingerprint(timeZone).stream().filter(line -> line.startsWith(PROBE)).findFirst().orElseThrow();
	}

	private List<String> fingerprint(String timeZone) throws Exception {
		assertThat(Files.isRegularFile(SCRIPT)).isTrue();
		database.container().copyFileToContainer(MountableFile.forHostPath(SCRIPT), "/tmp/db-fingerprint.sql");
		ExecResult result = database.container().execInContainer("sh", "-c", "PGTZ=" + timeZone + " psql -X -q -At -U "
				+ database.container().getUsername() + " -d " + database.name() + " -f - < /tmp/db-fingerprint.sql");
		assertThat(result.getExitCode()).as(result.getStderr()).isZero();
		return result.getStdout().lines().toList();
	}
}
