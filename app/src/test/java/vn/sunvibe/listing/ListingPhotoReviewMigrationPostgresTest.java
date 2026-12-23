package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The migrations of the photo order, the marks, the two photo reasons, the intake's health and the read counts
 * (listing-publish E06-S13 spec 5.4) on a PostgreSQL of their own that held photos and a decision before them: migrated to
 * the last version before this slice, filled, then migrated to the latest one. The earlier rows keep their values and get
 * the defaults, each new rule refuses its row by name, the two new tables have their columns, and every file bounds its
 * lock wait. Without Spring; needs Docker, like {@code FlywayPostgresMigrationTest}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingPhotoReviewMigrationPostgresTest {

	/** The last version before this slice. */
	private static final String PREVIOUS_VERSION = "202612211105";

	private static final String COVER_INDEX_FILE = "V202612221001__index_listing_revision_photos_cover.sql";

	private static final List<String> MIGRATIONS = List.of("V202612221000__add_listing_revision_photo_order.sql",
			COVER_INDEX_FILE, "V202612221002__add_listing_photo_bar.sql",
			"V202612221003__validate_listing_photo_order_and_bar.sql", "V202612221004__widen_listing_review_reasons.sql",
			"V202612221005__validate_listing_review_reasons.sql", "V202612221006__create_listing_media_health.sql",
			"V202612221007__create_listing_photo_read_counts.sql");

	/** listing-publish BR-7, in its order. */
	private static final List<String> REASONS = List.of("CONTENT_MISMATCH", "PHOTO_NOT_ACCEPTED", "PHOTO_OUTSIDE_CONSENT",
			"TEXT_RULE_VIOLATION", "MISSING_INFORMATION", "TERMS_MISMATCH", "OTHER");

	private static final String CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
	private static final Pattern CONSTRAINT_NAME = Pattern.compile("constraint \"([^\"]+)\"");
	private static final String SALE = "01PHOREVSALE00000000000001";
	private static final String REVIEWER = "01PHOREVREVIEWER0000000001";
	private static final Timestamp AT = Timestamp.from(Instant.parse("2026-12-22T03:00:00Z"));
	private static final Timestamp LATER = Timestamp.from(Instant.parse("2026-12-22T04:00:00Z"));

	private final PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17.6-alpine"));
	private final AtomicInteger sequence = new AtomicInteger(1);
	private final List<String> created = new ArrayList<>();
	private JdbcTemplate jdbc;
	private String earlierListing;
	private List<Map<String, Object>> earlierPhotos;
	private List<Map<String, Object>> earlierMembers;
	private List<Map<String, Object>> earlierReviews;

	@BeforeAll
	void migrateRowsOfTheOldSchemaThenThisSlice() {
		postgres.start();
		DriverManagerDataSource dataSource = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(),
				postgres.getPassword());
		jdbc = new JdbcTemplate(dataSource);

		Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").target(PREVIOUS_VERSION).load()
				.migrate();
		earlierListing = insertListing();
		String waiting = insertPhoto(photo(earlierListing));
		String ready = insertPhoto(ready(earlierListing));
		insert("listing_revision_photos", member(earlierListing, waiting));
		insert("listing_revision_photos",
				with(member(earlierListing, ready), Map.of("removed_at", LATER, "removed_by", SALE)));
		insertReview(earlierListing, "CONTENT_MISMATCH,OTHER");
		created.clear();
		earlierPhotos = rowsOf("listing_photos", "id");
		earlierMembers = rowsOf("listing_revision_photos", "photo_id");
		earlierReviews = rowsOf("listing_revision_reviews", "revision_id");

		Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
	}

	@AfterAll
	void stop() {
		postgres.stop();
	}

	/** A listing takes its photos, memberships and decisions with it. */
	@AfterEach
	void deleteRows() {
		for (String listing : created) {
			jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", listing);
			jdbc.update("DELETE FROM listings WHERE id = ?", listing);
		}
		created.clear();
	}

	/** Spec 5.4: no backfill. An earlier photo has no place, is no cover, is not named and is not marked. */
	@Test
	void migrate_rowsOfTheOldSchema_surviveWithDefaults() {
		assertAll(
				() -> assertEquals(2, earlierPhotos.size()),
				() -> assertEquals(2, earlierMembers.size()),
				() -> assertEquals(1, earlierReviews.size()));

		Map<String, Object> noMark = new LinkedHashMap<>();
		noMark.put("barred_at", null);
		noMark.put("barred_by", null);
		Map<String, Object> noPlace = new LinkedHashMap<>();
		noPlace.put("position", null);
		noPlace.put("is_cover", false);
		noPlace.put("not_accepted", false);
		assertAll(
				() -> assertEquals(earlierPhotos.stream().map(row -> with(row, noMark)).toList(),
						rowsOf("listing_photos", "id")),
				() -> assertEquals(earlierMembers.stream().map(row -> with(row, noPlace)).toList(),
						rowsOf("listing_revision_photos", "photo_id")),
				() -> assertEquals(earlierReviews, rowsOf("listing_revision_reviews", "revision_id")));
	}

	/** Spec 5.4: a revision has one cover at most; a photo that was taken out keeps its flag and is in nobody's way. */
	@Test
	void insert_secondCover_refusedUnlessTheFirstWasRemoved() {
		String listing = insertListing();
		String first = insertPhoto(ready(listing));
		insert("listing_revision_photos", with(member(listing, first), Map.of("is_cover", true)));
		Map<String, Object> second = with(member(listing, insertPhoto(ready(listing))), Map.of("is_cover", true));

		assertEquals("uq_listing_revision_photos_cover", nameOf(() -> insert("listing_revision_photos", second)));

		jdbc.update("UPDATE listing_revision_photos SET removed_at = ?, removed_by = ? WHERE photo_id = ?", LATER, SALE,
				first);
		assertNull(nameOf(() -> insert("listing_revision_photos", second)));
		assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM listing_revision_photos WHERE listing_id = ? AND is_cover",
				Integer.class, listing));
		assertEquals("(listing_id, revision_no) WHERE (is_cover AND (removed_at IS NULL)) true",
				jdbc.queryForObject("SELECT substring(pg_get_indexdef(indexrelid) from '\\(.*\\)$') || ' ' || indisunique"
						+ " FROM pg_index WHERE indexrelid = 'uq_listing_revision_photos_cover'::regclass", String.class));
	}

	@Test
	void insert_eachBrokenRule_refusedByItsConstraint() {
		String listing = insertListing();
		String photo = insertPhoto(ready(listing));
		Map<String, Object> count = readCount("FULL");

		assertAll(
				() -> assertEquals("ck_listing_revision_photos_position", nameOf(() -> insert("listing_revision_photos",
						with(member(listing, photo), Map.of("position", 0))))),
				() -> assertEquals("ck_listing_photos_barred", nameOf(() -> insert("listing_photos",
						with(ready(listing), Map.of("barred_at", LATER))))),
				() -> assertEquals("ck_listing_photos_barred", nameOf(() -> insert("listing_photos",
						with(ready(listing), Map.of("barred_by", REVIEWER))))),
				() -> assertEquals("ck_listing_media_health_reason", nameOf(() -> jdbc.update(
						"UPDATE listing_media_health SET pause_reason = 'SWEEP_STALE'"))),
				() -> assertEquals("ck_listing_media_health_pause", nameOf(() -> jdbc.update(
						"UPDATE listing_media_health SET intake_paused_since = NULL"))),
				() -> assertEquals("ck_listing_media_health_pause", nameOf(() -> jdbc.update(
						"UPDATE listing_media_health SET pause_reason = NULL"))),
				() -> assertEquals("ck_listing_media_health_id", nameOf(() -> jdbc.update(
						"INSERT INTO listing_media_health (id, failure_seq) VALUES (2, 0)"))),
				() -> assertEquals("listing_media_health_pkey", nameOf(() -> jdbc.update(
						"INSERT INTO listing_media_health (id, failure_seq) VALUES (1, 0)"))),
				() -> assertEquals("ck_listing_photo_read_counts_kind", nameOf(() -> insert("listing_photo_read_counts",
						with(count, Map.of("kind", "ORIGINAL"))))),
				() -> assertEquals("ck_listing_photo_read_counts_reads", nameOf(() -> insert("listing_photo_read_counts",
						with(count, Map.of("reads", 0))))));
		assertAll(
				() -> assertNull(nameOf(() -> insert("listing_revision_photos",
						with(member(listing, photo), Map.of("position", 1)))), "the first place"),
				() -> assertNull(nameOf(() -> insert("listing_photos",
						with(ready(listing), Map.of("barred_at", LATER, "barred_by", REVIEWER)))), "a whole mark"));
	}

	/** listing-publish BR-7: the seven reasons, one alone and all together, which the column holds. */
	@Test
	void insert_eachReasonAndAllSeven_accepted() {
		String allSeven = String.join(",", REASONS);
		assertEquals(118, allSeven.length());

		List<String> stored = new ArrayList<>(REASONS);
		stored.add(allSeven);
		assertAll(stored.stream().map(reasons -> () -> {
			String listing = insertListing();
			assertNull(nameOf(() -> insertReview(listing, reasons)), reasons);
			assertEquals(reasons, jdbc.queryForObject(
					"SELECT change_reasons FROM listing_revision_reviews WHERE listing_id = ?", String.class, listing));
		}));
		String listing = insertListing();
		assertEquals("ck_listing_revision_reviews_reasons", nameOf(() -> insertReview(listing, "PHOTO_TOO_DARK")));
	}

	/** Spec 5.4, 5.5: one row, and the intake is closed until the first clean sweep. */
	@Test
	void healthTable_seeded_pausedNotStarted() {
		assertEquals(List.of(
						"id smallint - NO", "failure_seq bigint - NO", "last_failure_at timestamp with time zone - YES",
						"last_sweep_ok_at timestamp with time zone - YES", "last_probe_ok_at timestamp with time zone - YES",
						"last_worker_beat_at timestamp with time zone - YES",
						"intake_paused_since timestamp with time zone - YES", "pause_reason character varying 20 YES"),
				columnsOf("listing_media_health"));

		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM listing_media_health");
		assertAll(
				() -> assertEquals(1, row.get("id")),
				() -> assertEquals(0L, row.get("failure_seq")),
				() -> assertEquals("NOT_STARTED", row.get("pause_reason")),
				() -> assertNotNull(row.get("intake_paused_since")),
				() -> assertNull(row.get("last_failure_at")),
				() -> assertNull(row.get("last_sweep_ok_at")),
				() -> assertNull(row.get("last_probe_ok_at")),
				() -> assertNull(row.get("last_worker_beat_at")));
	}

	@Test
	void readCountsTable_columnsAndKey_asSpecified() {
		assertEquals(List.of(
						"user_id character varying 26 NO", "hour_start timestamp with time zone - NO",
						"kind character varying 10 NO", "reads integer - NO", "refused_at timestamp with time zone - YES"),
				columnsOf("listing_photo_read_counts"));

		for (String kind : List.of("FULL", "PREVIEW", "THUMBNAIL")) {
			assertNull(nameOf(() -> insert("listing_photo_read_counts", readCount(kind))), kind);
		}
		assertEquals("listing_photo_read_counts_pkey",
				nameOf(() -> insert("listing_photo_read_counts", with(readCount("FULL"), Map.of("reads", 7)))));
		assertNull(nameOf(() -> insert("listing_photo_read_counts", with(readCount("FULL"), Map.of("hour_start", LATER)))),
				"the next hour counts on its own");
		assertEquals("PRIMARY KEY (user_id, hour_start, kind)", jdbc.queryForObject("SELECT pg_get_constraintdef(oid)"
				+ " FROM pg_constraint WHERE conname = 'listing_photo_read_counts_pkey'", String.class));
	}

	@Test
	void constraints_afterMigration_validated() {
		String tables = "('listing_photos'::regclass, 'listing_revision_photos'::regclass,"
				+ " 'listing_revision_reviews'::regclass, 'listing_media_health'::regclass,"
				+ " 'listing_photo_read_counts'::regclass)";
		assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM pg_constraint WHERE conname IN"
				+ " ('ck_listing_revision_photos_position', 'ck_listing_photos_barred', 'ck_listing_revision_reviews_reasons')"
				+ " AND conrelid IN " + tables, Integer.class));
		assertEquals(List.of(), jdbc.queryForList(
				"SELECT conname FROM pg_constraint WHERE NOT convalidated AND conrelid IN " + tables, String.class));
		assertEquals(List.of(), jdbc.queryForList("SELECT indexrelid::regclass::text FROM pg_index WHERE"
				+ " NOT (indisvalid AND indisready) AND indrelid IN " + tables, String.class));
	}

	/** flyway.md: every file waits a bounded time for its lock. */
	@Test
	void migrations_eachFile_startsWithItsLockTimeout() throws IOException {
		for (String migration : MIGRATIONS) {
			assertEquals("SET LOCAL lock_timeout = '5s'", statementsOf(migration).getFirst(), migration);
		}
	}

	/** flyway.md: a plain CREATE INDEX blocks writes for its build, so nothing else waits in its file. */
	@Test
	void coverIndexFile_holdsTheIndexAlone() throws IOException {
		List<String> statements = statementsOf(COVER_INDEX_FILE);

		assertEquals(2, statements.size(), statements.toString());
		assertTrue(statements.getLast().startsWith("CREATE UNIQUE INDEX uq_listing_revision_photos_cover "),
				statements.getLast());
	}

	/** The statements of a migration, without its comment lines. */
	private List<String> statementsOf(String migration) throws IOException {
		try (InputStream in = getClass().getClassLoader().getResourceAsStream("db/migration/" + migration)) {
			assertNotNull(in, migration);
			String sql = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
					.map(String::strip)
					.filter(line -> !line.isEmpty() && !line.startsWith("--"))
					.collect(Collectors.joining(" "));
			return Arrays.stream(sql.split(";")).map(String::strip).filter(statement -> !statement.isEmpty()).toList();
		}
	}

	/** The rows written before this slice's migrations, every column of each. */
	private List<Map<String, Object>> rowsOf(String table, String order) {
		return jdbc.queryForList("SELECT * FROM " + table + " WHERE listing_id = ? ORDER BY " + order, earlierListing)
				.stream().map(row -> (Map<String, Object>) new LinkedHashMap<>(row)).toList();
	}

	private List<String> columnsOf(String table) {
		return jdbc.queryForList("SELECT column_name || ' ' || data_type || ' '"
				+ " || coalesce(character_maximum_length::text, '-') || ' ' || is_nullable"
				+ " FROM information_schema.columns WHERE table_schema = current_schema()"
				+ " AND table_name = ? ORDER BY ordinal_position", String.class, table);
	}

	/** The name of the constraint that refused the write, or null when it was accepted. */
	private static String nameOf(Runnable write) {
		try {
			write.run();
			return null;
		} catch (DataAccessException e) {
			Matcher name = CONSTRAINT_NAME.matcher(String.valueOf(e.getMostSpecificCause().getMessage()));
			return name.find() ? name.group(1) : e.getMostSpecificCause().getMessage();
		}
	}

	private void insert(String table, Map<String, Object> row) {
		jdbc.update("INSERT INTO " + table + " (" + String.join(", ", row.keySet()) + ") VALUES ("
				+ String.join(", ", row.keySet().stream().map(column -> "?").toList()) + ")", row.values().toArray());
	}

	private static Map<String, Object> with(Map<String, Object> row, Map<String, Object> changes) {
		Map<String, Object> changed = new LinkedHashMap<>(row);
		changed.putAll(changes);
		return changed;
	}

	private Map<String, Object> photo(String listing) {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("id", id());
		row.put("listing_id", listing);
		row.put("uploaded_by", SALE);
		row.put("upload_key", id());
		row.put("photographer_id", SALE);
		row.put("captured_on", Date.valueOf(LocalDate.of(2026, 12, 21)));
		row.put("space_label", "BEDROOM");
		row.put("taken_at_unit", true);
		row.put("unit_unoccupied", true);
		row.put("taken_while_permitted", true);
		row.put("size_bytes", 1L);
		row.put("content_sha256", "a".repeat(64));
		row.put("status", "AWAITING_CONTENT");
		row.put("created_at", AT);
		row.put("upload_deadline", LATER);
		return row;
	}

	private Map<String, Object> ready(String listing) {
		return with(photo(listing), Map.of("status", "READY", "received_at", AT, "quarantine_key", "a-quarantine-key",
				"finished_at", LATER));
	}

	private static Map<String, Object> member(String listing, String photo) {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("listing_id", listing);
		row.put("revision_no", 1);
		row.put("photo_id", photo);
		row.put("added_at", AT);
		return row;
	}

	private static Map<String, Object> readCount(String kind) {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("user_id", SALE);
		row.put("hour_start", AT);
		row.put("kind", kind);
		row.put("reads", 1);
		return row;
	}

	private String insertPhoto(Map<String, Object> row) {
		insert("listing_photos", row);
		return (String) row.get("id");
	}

	/** The return of the listing's revision 1 with these reasons. */
	private void insertReview(String listing, String changeReasons) {
		jdbc.update("INSERT INTO listing_revision_reviews (revision_id, listing_id, outcome, change_reasons, note,"
				+ " decided_by, decided_at) SELECT id, listing_id, 'NEEDS_CHANGES', ?, 'Ghi chú', ?, ?"
				+ " FROM listing_revisions WHERE listing_id = ?", changeReasons, REVIEWER, LATER, listing);
	}

	/** A listing with its revision 1, a Draft. */
	private String insertListing() {
		String listing = id();
		created.add(listing);
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
				+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, 'UNPUBLISHED', ?, ?, ?)", listing, code(),
				id(), id(), SALE, AT, AT);
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at, updated_at)"
				+ " VALUES (?, ?, 1, 'DRAFT', ?, ?, ?)", id(), listing, SALE, AT, AT);
		return listing;
	}

	private String id() {
		return String.format("01PHOREV%018d", sequence.getAndIncrement());
	}

	/** A listing code no other row of this database holds: TD-PHRV- and four letters of the sequence. */
	private String code() {
		int n = sequence.getAndIncrement();
		StringBuilder suffix = new StringBuilder();
		for (int digit = 0; digit < 4; digit++) {
			suffix.insert(0, CODE_ALPHABET.charAt(n % CODE_ALPHABET.length()));
			n /= CODE_ALPHABET.length();
		}
		return "TD-PHRV-" + suffix;
	}
}
