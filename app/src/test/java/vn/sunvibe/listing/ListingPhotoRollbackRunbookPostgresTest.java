package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.media.common.VariantKind;

/**
 * The checks before a rollback of the listing photos and the reads of an incident in scripts/ops/README.md section 7
 * (listing-publish E06-S13 spec 5.10; SV-393 item 5): each statement is read from the file and run on a PostgreSQL that
 * holds what it looks for. Without Spring; needs Docker, like {@code FlywayPostgresMigrationTest}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingPhotoRollbackRunbookPostgresTest {

	private static final String BELOW_THIS_SLICE = "**Listing photos before a rollback below E06-S13**";
	private static final String BELOW_THE_SLICE_BEFORE = "**Listing photos before a rollback below E06-S12**";
	private static final String HEALTH = "**The health of the listing photo intake**";
	private static final String UNDELETED_COPY = "**A copy of a listing photo that could not be deleted**";
	private static final Pattern STATEMENT = Pattern.compile(
			"psql \"\\$DATABASE_URL\" -v ON_ERROR_STOP=1 -c \"(SELECT [^\"]+)\"");
	private static final String CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
	private static final String SALE = "01PHORBKSALE00000000000001";
	private static final String REVIEWER = "01PHORBKREVIEWER0000000001";
	private static final Timestamp AT = Timestamp.from(Instant.parse("2026-12-22T03:00:00Z"));
	private static final Timestamp LATER = Timestamp.from(Instant.parse("2026-12-22T04:00:00Z"));

	private final PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17.6-alpine"));
	private final AtomicInteger sequence = new AtomicInteger(1);
	private JdbcTemplate jdbc;

	@BeforeAll
	void migrate() {
		postgres.start();
		DriverManagerDataSource dataSource = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(),
				postgres.getPassword());
		jdbc = new JdbcTemplate(dataSource);
		Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
	}

	@AfterAll
	void stop() {
		postgres.stop();
	}

	/** The photos and the decisions go with their listing and its revisions. */
	@AfterEach
	void deleteRows() {
		jdbc.update("DELETE FROM listing_history");
		jdbc.update("DELETE FROM listing_revisions");
		jdbc.update("DELETE FROM listings");
	}

	/** Older code reads neither the action, version 2 nor the two reasons, and takes a marked photo's bytes again. */
	@Test
	void readme_rollbackStatement_countsEachOfTheFiveCases() throws IOException {
		String statement = statementOf(BELOW_THIS_SLICE);
		List<Long> counts = new ArrayList<>();

		insertHistory("PHOTOS_ARRANGED");
		counts.add(count(statement));
		insertApproval(2);
		counts.add(count(statement));
		insertReturn("PHOTO_NOT_ACCEPTED");
		counts.add(count(statement));
		insertReturn("CONTENT_MISMATCH,PHOTO_OUTSIDE_CONSENT");
		counts.add(count(statement));
		insertPhoto("READY", REVIEWER);
		counts.add(count(statement));

		assertEquals(List.of(1L, 2L, 3L, 4L, 5L), counts);
	}

	/** What the slice before already wrote stands in no rollback's way: its photos, its decisions and its history. */
	@Test
	void readme_rollbackStatement_zeroWithoutThem() throws IOException {
		insertHistory("PHOTO_ADDED");
		insertApproval(1);
		insertReturn("CONTENT_MISMATCH,TEXT_RULE_VIOLATION,MISSING_INFORMATION,TERMS_MISMATCH,OTHER");
		insertPhoto("READY", null);

		assertEquals(0L, count(statementOf(BELOW_THIS_SLICE)));
	}

	/** SV-393 item 5: the source of a received photo is still in the quarantine, and code of E06-S11 never deletes it. */
	@Test
	void readme_earlierRollbackCheck_countsReceived() throws IOException {
		String statement = statementOf(BELOW_THE_SLICE_BEFORE);

		insertPhoto("AWAITING_CONTENT", null);
		assertEquals(0L, count(statement));
		insertPhoto("RECEIVED", null);
		assertEquals(1L, count(statement));
		insertPhoto("READY", null);
		assertEquals(2L, count(statement));
	}

	/** The two reads of an incident: the health row with its reason, and the recorded copies as the bucket names them. */
	@Test
	void readme_incidentStatements_answerHealthRowAndObjectKeys() throws IOException {
		String photo = insertPhoto("READY", null);
		jdbc.update("INSERT INTO listing_photo_variants (photo_id, variant, attempt, sha256, size_bytes, width, height,"
				+ " processor_version, created_at) VALUES (?, 'PREVIEW', 2, ?, 1, 1, 1, 'dev-8.17.2', ?)", photo,
				"b".repeat(64), LATER);

		assertEquals("NOT_STARTED", jdbc.queryForMap(statementOf(HEALTH)).get("pause_reason"));
		assertEquals(List.of(PhotoObjectKeys.variant(photo, 2, VariantKind.PREVIEW)),
				jdbc.queryForList(statementOf(UNDELETED_COPY), String.class));
	}

	/** The one statement that the README gives under this heading, up to the next entry (whitespace as one space). */
	private static String statementOf(String heading) throws IOException {
		String readme = Files.readString(readmePath(), StandardCharsets.UTF_8).replaceAll("\\s+", " ");
		int start = readme.indexOf("- " + heading);
		assertTrue(start >= 0, "scripts/ops/README.md lacks: " + heading);
		int next = readme.indexOf(" - **", start);
		Matcher statements = STATEMENT.matcher(readme.substring(start, next < 0 ? readme.length() : next));
		assertTrue(statements.find(), "scripts/ops/README.md gives no statement under: " + heading);
		String statement = statements.group(1);
		assertFalse(statements.find(), "scripts/ops/README.md gives a second statement under: " + heading);
		return statement;
	}

	private static Path readmePath() {
		Path fromModule = Path.of("..", "scripts", "ops", "README.md");
		return Files.exists(fromModule) ? fromModule : Path.of("scripts", "ops", "README.md");
	}

	private long count(String statement) {
		return jdbc.queryForObject(statement, Long.class);
	}

	private void insertHistory(String action) {
		jdbc.update("INSERT INTO listing_history (id, listing_id, action, revision_no, actor_user_id, occurred_at)"
				+ " VALUES (?, ?, ?, 1, ?, ?)", id(), insertListing(), action, SALE, AT);
	}

	private void insertApproval(int checklistVersion) {
		jdbc.update("INSERT INTO listing_revision_reviews (revision_id, listing_id, outcome, checklist_version, decided_by,"
				+ " decided_at) SELECT id, listing_id, 'APPROVED', ?, ?, ? FROM listing_revisions WHERE listing_id = ?",
				checklistVersion, REVIEWER, LATER, insertListing());
	}

	private void insertReturn(String changeReasons) {
		jdbc.update("INSERT INTO listing_revision_reviews (revision_id, listing_id, outcome, change_reasons, note,"
				+ " decided_by, decided_at) SELECT id, listing_id, 'NEEDS_CHANGES', ?, 'Ghi chú', ?, ?"
				+ " FROM listing_revisions WHERE listing_id = ?", changeReasons, REVIEWER, LATER, insertListing());
	}

	/** A photo of a new listing, marked by the user when there is one. */
	private String insertPhoto(String status, String barredByOrNull) {
		String photo = id();
		boolean arrived = !status.equals("AWAITING_CONTENT");
		jdbc.update("INSERT INTO listing_photos (id, listing_id, uploaded_by, upload_key, photographer_id, captured_on,"
				+ " space_label, taken_at_unit, unit_unoccupied, taken_while_permitted, size_bytes, content_sha256, status,"
				+ " created_at, upload_deadline, received_at, quarantine_key, finished_at, barred_at, barred_by)"
				+ " VALUES (?, ?, ?, ?, ?, ?, 'BEDROOM', true, true, true, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?)", photo,
				insertListing(),SALE, id(), SALE, Date.valueOf(LocalDate.of(2026, 12, 21)), "a".repeat(64), status, AT,
				LATER, arrived ? AT : null, arrived ? "a-quarantine-key" : null, status.equals("READY") ? LATER : null,
				barredByOrNull == null ? null : LATER, barredByOrNull);
		return photo;
	}

	/** A listing with its revision 1, a Draft. */
	private String insertListing() {
		String listing = id();
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
				+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, 'UNPUBLISHED', ?, ?, ?)", listing, code(),
				id(), id(), SALE, AT, AT);
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at, updated_at)"
				+ " VALUES (?, ?, 1, 'DRAFT', ?, ?, ?)", id(), listing, SALE, AT, AT);
		return listing;
	}

	private String id() {
		return String.format("01PHORBK%018d", sequence.getAndIncrement());
	}

	/** A listing code no other row of this database holds: TD-PHRB- and four letters of the sequence. */
	private String code() {
		int n = sequence.getAndIncrement();
		StringBuilder suffix = new StringBuilder();
		for (int digit = 0; digit < 4; digit++) {
			suffix.insert(0, CODE_ALPHABET.charAt(n % CODE_ALPHABET.length()));
			n /= CODE_ALPHABET.length();
		}
		return "TD-PHRB-" + suffix;
	}
}
