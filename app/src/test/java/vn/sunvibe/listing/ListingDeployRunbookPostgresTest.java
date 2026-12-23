package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import vn.sunvibe.PostgresContainerConfig;

/**
 * The listing entries of scripts/ops/README.md section 7 on a deploy and after a rollback (SV-333, SV-337, SV-340,
 * SV-342, SV-371, SV-424): each psql statement is read from the file and run on a PostgreSQL that holds what it looks
 * for. Without Spring; needs Docker, like {@code FlywayPostgresMigrationTest}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingDeployRunbookPostgresTest {

	private static final String PHOTO_REVIEW_DEPLOY = "**The deploy of the photo review";
	private static final String VALIDATE_FAILED = "**A deploy that stops at a `VALIDATE CONSTRAINT` file**";
	private static final String LISTING_JOB = "**The listing job after a rollback**";
	private static final String STOPS = "**Pause and urgent unpublish after a rollback**";
	private static final Pattern STATEMENT = Pattern.compile(
			"psql \"\\$DATABASE_URL\" -v ON_ERROR_STOP=1 -c \"((?:SELECT|DELETE) [^\"]+)\"");
	private static final String CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
	private static final String SALE = "01DEPRBSALE000000000000001";
	private static final Timestamp AT = Timestamp.from(Instant.parse("2026-12-22T03:00:00Z"));

	private final PostgreSQLContainer postgres = new PostgreSQLContainer(PostgresContainerConfig.IMAGE);
	private final AtomicInteger sequence = new AtomicInteger(1);
	private JdbcTemplate jdbc;

	@BeforeAll
	void migrate() {
		postgres.start();
		jdbc = new JdbcTemplate(dataSource(postgres.getJdbcUrl()));
		migrate(jdbc, null);
	}

	@AfterAll
	void stop() {
		postgres.stop();
	}

	@AfterEach
	void deleteRows() {
		jdbc.update("DELETE FROM listing_public_fingerprints");
		jdbc.update("DELETE FROM listings");
	}

	/** The numbers the entry asks for are those of a database that ran all eight files; no photo, so nothing to index. */
	@Test
	void readme_photoReviewDeploy_answersTheNumbersItNames() throws IOException {
		List<String> statements = statementsOf(PHOTO_REVIEW_DEPLOY, 2);
		Map<String, Object> answer = jdbc.queryForMap(statements.get(1));

		assertEquals(0L, jdbc.queryForObject(statements.get(0), Long.class));
		assertEquals(Map.of("files", 8L, "not_validated", 0L, "cover_index", 1L, "health_rows", 1L), answer);
		String named = String.format("`files` must be %s, `not_validated` %s, `cover_index` %s and `health_rows` %s:",
				answer.get("files"), answer.get("not_validated"), answer.get("cover_index"), answer.get("health_rows"));
		assertTrue(entryOf(PHOTO_REVIEW_DEPLOY).contains(named), "scripts/ops/README.md lacks: " + named);
	}

	/**
	 * One row from before the CHECKs that breaks one of them: the start fails at the VALIDATE file, a new row like it is
	 * refused all the same, the statement lists every rule not validated, only the named one finds a row, that row, and
	 * once it is corrected the same files run to the end.
	 */
	@Test
	void readme_validateFailed_namesTheRuleFindsTheRowAndTheSameFileRunsAgain() throws IOException {
		jdbc.execute("CREATE DATABASE validate_failed");
		JdbcTemplate old = new JdbcTemplate(dataSource(postgres.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)",
				"/validate_failed$1")));
		migrate(old, "202611201002");
		String listing = insertListing(old, "UNPUBLISHED");
		String broken = insertRevision(old, listing, 2, "PENDING_REVIEW");
		insertRevision(old, listing, 1, "REJECTED");

		FlywayException failure = assertThrows(FlywayException.class, () -> migrate(old, null));
		List<Map<String, Object>> rules = old.queryForList(statementsOf(VALIDATE_FAILED, 1).getFirst());
		Map<String, Object> rule = rules.stream()
				.filter(row -> failure.getMessage().contains("\"" + row.get("conname") + "\"")).findFirst().orElseThrow();
		List<String> found = new ArrayList<>();
		for (Map<String, Object> each : rules) {
			found.addAll(old.queryForList(rowsThatBreak(each), String.class));
		}
		String another = insertListing(old, "UNPUBLISHED");
		DataIntegrityViolationException refused = assertThrows(DataIntegrityViolationException.class,
				() -> insertRevision(old, another, 1, "PENDING_REVIEW"));

		assertTrue(failure.getMessage().contains("23514"), failure.getMessage());
		assertEquals(11, rules.size());
		assertEquals("listing_revisions", rule.get("table_name").toString());
		assertEquals(List.of(broken), found);
		assertEquals(List.of(broken), old.queryForList(rowsThatBreak(rule), String.class));
		assertTrue(refused.getMessage().contains(rule.get("conname").toString()), refused.getMessage());
		assertEquals(List.of("202611201101"), old.queryForList("SELECT version FROM flyway_schema_history"
				+ " WHERE version >= '202611201101'", String.class));

		old.update("UPDATE listing_revisions SET status = 'DRAFT' WHERE id = ?", broken);
		assertEquals(List.of(), old.queryForList(rowsThatBreak(rule), String.class));
		migrate(old, null);
		assertEquals(List.of(), old.queryForList(statementsOf(VALIDATE_FAILED, 1).getFirst()));
	}

	/** Every fingerprint goes and nothing else: the listings stay, and the check answers 0. */
	@Test
	void readme_listingJob_deletesEveryFingerprintAndChecksIt() throws IOException {
		List<String> statements = statementsOf(LISTING_JOB, 2);
		for (boolean visible : List.of(true, false)) {
			jdbc.update("INSERT INTO listing_public_fingerprints (listing_id, visible, listing_row_version, evaluated_at)"
					+ " VALUES (?, ?, 0, ?)", insertListing(jdbc, "PUBLISHED"), visible, AT);
		}

		assertEquals(2L, jdbc.queryForObject(statements.get(1), Long.class));
		assertEquals(2, jdbc.update(statements.get(0)));
		assertEquals(0L, jdbc.queryForObject(statements.get(1), Long.class));
		assertEquals(2L, jdbc.queryForObject("SELECT count(*) FROM listings", Long.class));
	}

	/** The two states older code has no command to leave, each listing by its code; no other state is in the answer. */
	@Test
	void readme_stops_namesPausedAndUrgentlyUnpublishedOnly() throws IOException {
		String statement = statementsOf(STOPS, 1).getFirst();
		for (String state : List.of("UNPUBLISHED", "PUBLISHED", "ARCHIVED")) {
			insertListing(jdbc, state);
		}
		assertEquals(List.of(), jdbc.queryForList(statement));

		List<Map<String, Object>> expected = new ArrayList<>();
		for (String state : List.of("PAUSED", "PAUSED", "URGENTLY_UNPUBLISHED")) {
			String listing = insertListing(jdbc, state);
			expected.add(Map.of("state", state, "code",
					jdbc.queryForObject("SELECT code FROM listings WHERE id = ?", String.class, listing)));
		}
		assertEquals(expected, jdbc.queryForList(statement));
	}

	/** Step 3 of the entry for this rule: what stands in its CHECK, negated. */
	private static String rowsThatBreak(Map<String, Object> rule) {
		String check = rule.get("rule").toString().replaceFirst("^CHECK ", "").replaceFirst(" NOT VALID$", "");
		return "SELECT id FROM " + rule.get("table_name") + " WHERE NOT " + check;
	}

	/** What the README says under this heading, up to the next entry (whitespace as one space). */
	private static String entryOf(String heading) throws IOException {
		String readme = Files.readString(readmePath(), StandardCharsets.UTF_8).replaceAll("\\s+", " ");
		int start = readme.indexOf("- " + heading);
		assertTrue(start >= 0, "scripts/ops/README.md lacks: " + heading);
		int next = readme.indexOf(" - **", start);
		return readme.substring(start, next < 0 ? readme.length() : next);
	}

	private static List<String> statementsOf(String heading, int expected) throws IOException {
		Matcher matcher = STATEMENT.matcher(entryOf(heading));
		List<String> statements = new ArrayList<>();
		while (matcher.find()) {
			statements.add(matcher.group(1));
		}
		assertEquals(expected, statements.size(), "statements under " + heading);
		return statements;
	}

	private static Path readmePath() {
		Path fromModule = Path.of("..", "scripts", "ops", "README.md");
		return Files.exists(fromModule) ? fromModule : Path.of("scripts", "ops", "README.md");
	}

	private DriverManagerDataSource dataSource(String url) {
		return new DriverManagerDataSource(url, postgres.getUsername(), postgres.getPassword());
	}

	/** Up to this version, or to the newest when there is none. */
	private static void migrate(JdbcTemplate database, String targetOrNull) {
		Flyway.configure().dataSource(database.getDataSource()).locations("classpath:db/migration")
				.target(targetOrNull == null ? "latest" : targetOrNull).load().migrate();
	}

	private String insertListing(JdbcTemplate database, String state) {
		String listing = id();
		database.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
				+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, ?, ?, ?, ?)", listing, code(), id(), id(),
				state, SALE, AT, AT);
		return listing;
	}

	private String insertRevision(JdbcTemplate database, String listing, int revisionNo, String status) {
		String revision = id();
		database.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at,"
				+ " updated_at) VALUES (?, ?, ?, ?, ?, ?, ?)", revision, listing, revisionNo, status, SALE, AT, AT);
		return revision;
	}

	private String id() {
		return String.format("01DEPRBK%018d", sequence.getAndIncrement());
	}

	/** A listing code no other row of this database holds: TD-DPRB- and four letters of the sequence. */
	private String code() {
		int n = sequence.getAndIncrement();
		StringBuilder suffix = new StringBuilder();
		for (int digit = 0; digit < 4; digit++) {
			suffix.insert(0, CODE_ALPHABET.charAt(n % CODE_ALPHABET.length()));
			n /= CODE_ALPHABET.length();
		}
		return "TD-DPRB-" + suffix;
	}
}
