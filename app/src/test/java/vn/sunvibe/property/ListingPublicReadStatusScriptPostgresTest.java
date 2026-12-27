package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.utility.MountableFile;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.PostgresContainerConfig.PostgresTestDatabase;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.outbox.ListingChangedEvent;

/**
 * The check query of the public read (runbook section D, listing-publish E06-S7), run as written with psql: which checks it
 * prints and in which order, and that its count of dead rows is of the consumer {@code listing-unit-advertising} alone
 * (listing-detail E07-S4 spec 8.1). The class annotations are the persistence tests' set as written, so it shares their
 * context. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingPublicReadStatusScriptPostgresTest {

	private static final Path SCRIPT = Path.of("..", "scripts", "ops", "listing-public-read-status.sql");
	private static final List<String> CHECKS = List.of("published_listings", "publication_rows", "published_without_row",
			"row_of_a_stopped_listing", "row_not_of_the_live_revision", "listing_job_last_start", "last_visibility_change",
			"visible_by_the_job", "rows_the_job_has_not_seen", "dead_unit_advertising_rows", "reports");
	/** The migrated database every test database is copied from; it holds no row of a test. */
	private static final String MIGRATED = "sunvibe_template";
	private static final String EMPTY = "listing_public_read_empty";
	private static final String LISTING_ID = "01HZX3M5Q8R2T4V6W8Y0A2C4E6";

	@Autowired
	private PostgresTestDatabase database;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	@Qualifier("Snowflake")
	private IdGenerator<Long> snowflake;

	private final List<Long> rows = new ArrayList<>();

	@AfterEach
	void deleteRows() {
		rows.forEach(id -> jdbc.update("delete from outbox_events where id = ?", id));
	}

	@Test
	void script_emptyDatabase_checksInTheirOrder() throws Exception {
		String user = database.container().getUsername();
		inContainer("createdb", "-U", user, "-T", MIGRATED, EMPTY);
		try {
			List<String> lines = lines(EMPTY);

			assertEquals(CHECKS, lines.stream().map(line -> line.split("\\|", -1)[0]).toList());
			assertEquals(List.of("0", "0", "0", "0", "0", "never", "never", "0", "0", "0", "0"),
					lines.stream().map(line -> line.split("\\|", -1)[1]).toList());
		} finally {
			inContainer("dropdb", "-U", user, EMPTY);
		}
	}

	@Test
	void script_deadUnitAdvertisingRow_movesItsCountByOne() throws Exception {
		Map<String, String> before = checks();

		insertRow("listing-unit-advertising", "PENDING");
		insertRow("listing-page", "DEAD");
		assertEquals(before, checks());

		insertRow("listing-unit-advertising", "DEAD");
		Map<String, String> expected = new LinkedHashMap<>(before);
		expected.computeIfPresent("dead_unit_advertising_rows", (check, count) -> String.valueOf(Integer.parseInt(count) + 1));
		assertEquals(expected, checks());
	}

	/** The value of each check on this context's database; the codes that follow the checks are left out. */
	private Map<String, String> checks() throws Exception {
		List<String> lines = lines(database.name());
		Map<String, String> values = new LinkedHashMap<>();
		for (String line : lines.subList(0, CHECKS.size())) {
			String[] fields = line.split("\\|", -1);
			values.put(fields[0], fields[1]);
		}
		assertEquals(CHECKS, List.copyOf(values.keySet()));
		return values;
	}

	/** The lines the script prints on the database, each of three fields. */
	private List<String> lines(String databaseName) throws Exception {
		assertTrue(Files.isRegularFile(SCRIPT), "script missing: " + SCRIPT.toAbsolutePath().normalize());
		String copy = "/tmp/" + SCRIPT.getFileName();
		database.container().copyFileToContainer(MountableFile.forHostPath(SCRIPT), copy);
		List<String> lines = inContainer("psql", "-X", "-U", database.container().getUsername(), "-d", databaseName, "-f", copy)
				.getStdout().lines().toList();
		for (String line : lines) {
			String[] fields = line.split("\\|", -1);
			assertEquals(3, fields.length, line);
			assertFalse(fields[2].isBlank(), line);
		}
		return lines;
	}

	private ExecResult inContainer(String... command) throws Exception {
		ExecResult result = database.container().execInContainer(command);
		assertEquals(0, result.getExitCode(), result.getStderr());
		return result;
	}

	private void insertRow(String consumer, String status) {
		long id = snowflake.generateId();
		Timestamp at = Timestamp.from(Instant.now());
		jdbc.update("insert into outbox_events (id, event_id, event_type, event_version, consumer, source_module,"
				+ " aggregate_type, aggregate_id, payload, occurred_at, status, attempts, next_attempt_at)"
				+ " values (?, ?, ?, 1, ?, 'listing', 'listing', ?, cast(? as jsonb), ?, ?, 0, ?)", id, id,
				ListingChangedEvent.TYPE, consumer, LISTING_ID, "{\"listingId\":\"" + LISTING_ID + "\"}", at, status, at);
		rows.add(id);
	}
}
