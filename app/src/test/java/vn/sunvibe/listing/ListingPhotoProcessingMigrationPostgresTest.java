package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
 * The migrations of photo processing (listing-publish E06-S12 spec 5.4) on a PostgreSQL of their own that held photos
 * before them: migrated to the last version before this slice, filled, then migrated to the latest one. The earlier rows
 * stay as they were, each new rule refuses its row by name, the two new tables have their columns, CHECKs, indexes and
 * cascades, survey's hash index is there, and every file bounds its lock wait. Without Spring; needs Docker, like
 * {@code FlywayPostgresMigrationTest}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingPhotoProcessingMigrationPostgresTest {

	/** The last version before this slice. */
	private static final String PREVIOUS_VERSION = "202612211001";

	private static final List<String> MIGRATIONS = List.of("V202612211100__widen_listing_photo_states.sql",
			"V202612211101__validate_listing_photo_states.sql", "V202612211102__create_listing_photo_jobs.sql",
			"V202612211103__create_listing_photo_variants.sql", "V202612211104__index_listing_photos.sql",
			"V202612211105__index_survey_media_variants_sha256.sql");

	/** listing-publish E06-S12 spec 4.1, in its order. */
	private static final List<String> REASONS = List.of("UNSUPPORTED_FORMAT", "UNREADABLE", "ANIMATED", "MOTION_PHOTO",
			"COMPOSITE_FILE", "TOO_MANY_PIXELS", "MALWARE_DETECTED", "SCAN_LIMIT_EXCEEDED");

	private static final String CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
	private static final Pattern CONSTRAINT_NAME = Pattern.compile("constraint \"([^\"]+)\"");
	private static final String SALE = "01PHOPROSALE00000000000001";
	private static final Timestamp AT = Timestamp.from(Instant.parse("2026-12-21T03:00:00Z"));
	private static final Timestamp LATER = Timestamp.from(Instant.parse("2026-12-21T04:00:00Z"));
	private static final String TOKEN = "C".repeat(26);

	private final PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17.6-alpine"));
	private final AtomicInteger sequence = new AtomicInteger(1);
	private final List<String> created = new ArrayList<>();
	private JdbcTemplate jdbc;
	private String earlierAwaiting;
	private String earlierReceived;
	private List<Map<String, Object>> earlierRows;

	@BeforeAll
	void migratePhotosOfTheOldSchemaThenProcessing() {
		postgres.start();
		DriverManagerDataSource dataSource = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(),
				postgres.getPassword());
		jdbc = new JdbcTemplate(dataSource);

		Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").target(PREVIOUS_VERSION).load()
				.migrate();
		String listing = insertListing();
		earlierAwaiting = insertPhoto(photo(listing));
		earlierReceived = insertPhoto(with(photo(listing), received()));
		created.clear();
		earlierRows = earlierPhotos();

		Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
	}

	@AfterAll
	void stop() {
		postgres.stop();
	}

	/** A listing takes its photos, jobs and variants with it. */
	@AfterEach
	void deleteRows() {
		for (String listing : created) {
			jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", listing);
			jdbc.update("DELETE FROM listings WHERE id = ?", listing);
		}
		created.clear();
	}

	@Test
	void migrate_rowsOfTheOldSchema_surviveWithoutReasonOrFinish() {
		assertEquals(2, earlierRows.size());

		List<Map<String, Object>> expected = earlierRows.stream()
				.map(row -> {
					Map<String, Object> widened = new LinkedHashMap<>(row);
					widened.put("rejection_reason", null);
					widened.put("finished_at", null);
					widened.put("barred_at", null);
					widened.put("barred_by", null);
					return widened;
				})
				.toList();
		assertEquals(expected, earlierPhotos());
	}

	/** Spec 5.4: the statuses of a finished photo with the fields each needs. */
	@Test
	void insert_eachStatusWithItsFields_accepted() {
		String listing = insertListing();
		List<Map<String, Object>> rows = new ArrayList<>();
		rows.add(photo(listing));
		rows.add(with(photo(listing), received()));
		rows.add(with(photo(listing), finished("READY")));
		rows.add(with(photo(listing), finished("FAILED")));
		for (String reason : REASONS) {
			rows.add(with(with(photo(listing), finished("REJECTED")), Map.of("rejection_reason", reason)));
		}

		assertAll(rows.stream().map(row -> () -> assertNull(nameOf(() -> insert("listing_photos", row)), row.toString())));
		assertEquals(rows.size(), jdbc.queryForObject("SELECT count(*) FROM listing_photos WHERE listing_id = ?",
				Integer.class, listing));
	}

	@Test
	void insert_eachBrokenRule_refusedByItsConstraint() {
		String listing = insertListing();
		Map<String, Object> ready = finished("READY");
		Map<String, Object> rejected = with(finished("REJECTED"), Map.of("rejection_reason", "UNREADABLE"));

		assertAll(
				() -> refused("ck_listing_photos_status", photo(listing), with(received(), Map.of("status", "PROCESSED"))),
				() -> refused("ck_listing_photos_received_at", photo(listing),
						Map.of("status", "READY", "finished_at", LATER)),
				() -> refused("ck_listing_photos_received_unclaimed", photo(listing),
						with(ready, Map.of("claim_token", TOKEN, "claimed_until", LATER))),
				() -> refused("ck_listing_photos_rejection_reason", photo(listing),
						with(rejected, Map.of("rejection_reason", "TOO_DARK"))),
				() -> refused("ck_listing_photos_rejection_of_status", photo(listing), finished("REJECTED")),
				() -> refused("ck_listing_photos_rejection_of_status", photo(listing),
						with(ready, Map.of("rejection_reason", "UNREADABLE"))),
				() -> refused("ck_listing_photos_finished_at", photo(listing), with(received(), Map.of("status", "FAILED"))),
				() -> refused("ck_listing_photos_finished_at", photo(listing), with(received(), Map.of("finished_at", LATER))));
	}

	@Test
	void jobsTable_columnsChecksIndexes_asSpecified() {
		assertEquals(List.of(
						"photo_id character varying 26 NO", "uploaded_by character varying 26 NO",
						"state character varying 10 NO", "attempts integer - NO", "limit_hits integer - NO",
						"due_at timestamp with time zone - NO", "lease_token character 26 YES",
						"last_run_at timestamp with time zone - YES", "last_code character varying 40 YES",
						"created_at timestamp with time zone - NO", "finished_at timestamp with time zone - YES"),
				columnsOf("listing_photo_jobs"));

		String listing = insertListing();
		Map<String, Object> done = Map.of("state", "DONE", "finished_at", LATER);
		Map<String, Object> row = job(insertPhoto(with(photo(listing), received())));
		assertAll(
				() -> refused("ck_listing_photo_jobs_state", row, Map.of("state", "RUNNING")),
				() -> refused("ck_listing_photo_jobs_lease", row, with(done, Map.of("lease_token", TOKEN))),
				() -> refused("ck_listing_photo_jobs_finished_at", row, Map.of("state", "DONE")),
				() -> refused("ck_listing_photo_jobs_finished_at", row, Map.of("finished_at", LATER)),
				() -> refused("ck_listing_photo_jobs_attempts", row, Map.of("attempts", -1)),
				() -> refused("ck_listing_photo_jobs_limit_hits", row, Map.of("limit_hits", -1)),
				() -> refused("fk_listing_photo_jobs_photo", row, Map.of("photo_id", "01PHOPRONOPHOTO00000000001")));
		assertNull(nameOf(() -> insert("listing_photo_jobs", with(row, Map.of("lease_token", TOKEN)))), "a held job");
		refused("listing_photo_jobs_pkey", row, Map.of());
		assertNull(nameOf(() -> insert("listing_photo_jobs",
				with(job(insertPhoto(with(photo(listing), received()))), done))), "a finished job");

		assertEquals(List.of(
						"idx_listing_photo_jobs_due (due_at, photo_id) WHERE ((state)::text = 'PENDING'::text) false",
						"idx_listing_photo_jobs_uploader (uploaded_by, last_run_at) false",
						"listing_photo_jobs_pkey (photo_id) true"),
				indexesOf("listing_photo_jobs"));
	}

	@Test
	void variantsTable_columnsChecksIndex_asSpecified() {
		assertEquals(List.of(
						"photo_id character varying 26 NO", "variant character varying 10 NO", "attempt integer - NO",
						"sha256 character 64 NO", "size_bytes bigint - NO", "width integer - NO", "height integer - NO",
						"processor_version character varying 100 NO", "created_at timestamp with time zone - NO"),
				columnsOf("listing_photo_variants"));

		String photo = insertPhoto(with(photo(insertListing()), finished("READY")));
		Map<String, Object> full = variant(photo, "FULL", 12_582_912L);
		Map<String, Object> preview = variant(photo, "PREVIEW", 2_097_152L);
		Map<String, Object> thumbnail = variant(photo, "THUMBNAIL", 262_144L);
		assertAll(
				() -> refused("ck_listing_photo_variants_variant", full, Map.of("variant", "ORIGINAL", "size_bytes", 1L)),
				() -> refused("ck_listing_photo_variants_attempt", full, Map.of("attempt", 0)),
				() -> refused("ck_listing_photo_variants_sha256", full, Map.of("sha256", "A".repeat(64))),
				() -> refused("ck_listing_photo_variants_size_bytes", full, Map.of("size_bytes", 0L)),
				() -> refused("ck_listing_photo_variants_size_bytes", full, Map.of("size_bytes", 12_582_913L)),
				() -> refused("ck_listing_photo_variants_size_bytes", preview, Map.of("size_bytes", 2_097_153L)),
				() -> refused("ck_listing_photo_variants_size_bytes", thumbnail, Map.of("size_bytes", 262_145L)),
				() -> refused("ck_listing_photo_variants_width", full, Map.of("width", 0)),
				() -> refused("ck_listing_photo_variants_height", full, Map.of("height", 0)),
				() -> refused("ck_listing_photo_variants_processor_version", full,
						Map.of("processor_version", "dev 8.17")),
				() -> refused("fk_listing_photo_variants_photo", full, Map.of("photo_id", "01PHOPRONOPHOTO00000000001")));
		for (Map<String, Object> row : List.of(full, preview, thumbnail)) {
			assertNull(nameOf(() -> insert("listing_photo_variants", row)), "a variant of the largest size is taken");
		}
		refused("listing_photo_variants_pkey", full, Map.of("attempt", 2));

		assertEquals(List.of(
						"idx_listing_photo_variants_sha256 (sha256) false",
						"listing_photo_variants_pkey (photo_id, variant) true"),
				indexesOf("listing_photo_variants"));
	}

	@Test
	void deletePhoto_itsJobAndVariants_goWithIt() {
		String photo = insertPhoto(with(photo(insertListing()), finished("READY")));
		insert("listing_photo_jobs", with(job(photo), Map.of("state", "DONE", "finished_at", LATER)));
		insert("listing_photo_variants", variant(photo, "FULL", 1L));
		insert("listing_photo_variants", variant(photo, "THUMBNAIL", 1L));

		assertNull(nameOf(() -> jdbc.update("DELETE FROM listing_photos WHERE id = ?", photo)));

		assertEquals(0, countOf("listing_photo_jobs", photo));
		assertEquals(0, countOf("listing_photo_variants", photo));
	}

	/** Spec 5.4, the duplicate check of listing-publish BR-5: the hash of a survey photo's variant is looked up alone. */
	@Test
	void surveyVariants_hashIndex_exists() {
		assertEquals(List.of("idx_survey_media_variants_sha256 (sha256) false"),
				indexesOf("survey_media_variants").stream().filter(index -> index.contains("_sha256 ")).toList());
		assertEquals(List.of(), jdbc.queryForList("SELECT conname FROM pg_constraint WHERE NOT convalidated AND conrelid IN"
				+ " ('listing_photos'::regclass, 'listing_photo_jobs'::regclass, 'listing_photo_variants'::regclass)",
				String.class), "every constraint is validated");
	}

	/** flyway.md: every file waits a bounded time for its lock. */
	@Test
	void migrations_eachFile_startsWithItsLockTimeout() throws IOException {
		for (String migration : MIGRATIONS) {
			try (InputStream in = getClass().getClassLoader().getResourceAsStream("db/migration/" + migration)) {
				assertNotNull(in, migration);
				assertEquals("SET LOCAL lock_timeout = '5s';", new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
						.map(String::strip)
						.filter(line -> !line.isEmpty() && !line.startsWith("--"))
						.findFirst()
						.orElse(""), migration);
			}
		}
	}

	/** The two photos written before this slice's migrations, every column of the row. */
	private List<Map<String, Object>> earlierPhotos() {
		return jdbc.queryForList("SELECT * FROM listing_photos WHERE id IN (?, ?) ORDER BY id", earlierAwaiting,
				earlierReceived).stream().map(row -> (Map<String, Object>) new LinkedHashMap<>(row)).toList();
	}

	private List<String> columnsOf(String table) {
		return jdbc.queryForList("SELECT column_name || ' ' || data_type || ' '"
				+ " || coalesce(character_maximum_length::text, '-') || ' ' || is_nullable"
				+ " FROM information_schema.columns WHERE table_schema = current_schema()"
				+ " AND table_name = ? ORDER BY ordinal_position", String.class, table);
	}

	private List<String> indexesOf(String table) {
		return jdbc.queryForList("SELECT c.relname || ' ' || substring(pg_get_indexdef(c.oid) from '\\(.*\\)$') || ' '"
				+ " || i.indisunique FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid"
				+ " WHERE i.indrelid = ?::regclass ORDER BY c.relname", String.class, table);
	}

	private int countOf(String table, String photo) {
		return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE photo_id = ?", Integer.class, photo);
	}

	private void refused(String constraint, Map<String, Object> row, Map<String, Object> broken) {
		assertEquals(constraint, nameOf(() -> insert(tableOf(row), with(row, broken))), broken.toString());
	}

	private static String tableOf(Map<String, Object> row) {
		if (row.containsKey("variant")) {
			return "listing_photo_variants";
		}
		return row.containsKey("due_at") ? "listing_photo_jobs" : "listing_photos";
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

	/** What a photo whose bytes arrived holds. */
	private static Map<String, Object> received() {
		return Map.of("status", "RECEIVED", "received_at", AT, "quarantine_key", "a-quarantine-key");
	}

	private static Map<String, Object> finished(String status) {
		return with(received(), Map.of("status", status, "finished_at", LATER));
	}

	private Map<String, Object> photo(String listing) {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("id", id());
		row.put("listing_id", listing);
		row.put("uploaded_by", SALE);
		row.put("upload_key", id());
		row.put("photographer_id", SALE);
		row.put("captured_on", Date.valueOf(LocalDate.of(2026, 12, 20)));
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

	private static Map<String, Object> job(String photo) {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("photo_id", photo);
		row.put("uploaded_by", SALE);
		row.put("state", "PENDING");
		row.put("attempts", 0);
		row.put("limit_hits", 0);
		row.put("due_at", AT);
		row.put("created_at", AT);
		return row;
	}

	private static Map<String, Object> variant(String photo, String kind, long sizeBytes) {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("photo_id", photo);
		row.put("variant", kind);
		row.put("attempt", 1);
		row.put("sha256", "b".repeat(64));
		row.put("size_bytes", sizeBytes);
		row.put("width", 1);
		row.put("height", 1);
		row.put("processor_version", "dev-8.17.1");
		row.put("created_at", LATER);
		return row;
	}

	private String insertPhoto(Map<String, Object> row) {
		insert("listing_photos", row);
		return (String) row.get("id");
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
		return String.format("01PHOPRO%018d", sequence.getAndIncrement());
	}

	/** A listing code no other row of this database holds: TD-PHPR- and four letters of the sequence. */
	private String code() {
		int n = sequence.getAndIncrement();
		StringBuilder suffix = new StringBuilder();
		for (int digit = 0; digit < 4; digit++) {
			suffix.insert(0, CODE_ALPHABET.charAt(n % CODE_ALPHABET.length()));
			n /= CODE_ALPHABET.length();
		}
		return "TD-PHPR-" + suffix;
	}
}
