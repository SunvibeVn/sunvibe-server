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

import vn.sunvibe.PostgresContainerConfig;

/**
 * The tables of the public copies (listing-publish E06-S14 spec 5.2; E06S14-D2, D3) on a PostgreSQL of their own that held
 * a listing with a fingerprint before them: each table has the columns of the spec and no other, a state is tied to the
 * columns it needs, a photo cannot go while its copy is on record, and an image row goes with its publication. Without
 * Spring; needs Docker, like {@code FlywayPostgresMigrationTest}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingPhotoCopyMigrationPostgresTest {

	/** The last version before this slice. */
	private static final String PREVIOUS_VERSION = "202612301900";

	private static final List<String> MIGRATIONS = List.of("V202612311000__create_listing_photo_copies.sql",
			"V202612311001__create_listing_photo_copy_failures.sql", "V202612311002__create_listing_publication_photos.sql",
			"V202612311003__add_photo_scope_to_listing_public_fingerprints.sql");
	private static final String TABLES = "('listing_photo_copies'::regclass, 'listing_photo_copy_failures'::regclass,"
			+ " 'listing_publication_photos'::regclass)";

	private static final String CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
	private static final Pattern CONSTRAINT_NAME = Pattern.compile("constraint \"([^\"]+)\"");
	private static final String SALE = "01PHOCOPSALE00000000000001";
	private static final String TOKEN = "01PHOCOPTOKEN0000000000001";
	private static final Timestamp AT = Timestamp.from(Instant.parse("2026-12-31T03:00:00Z"));
	private static final Timestamp LATER = Timestamp.from(Instant.parse("2026-12-31T03:02:00Z"));

	private final PostgreSQLContainer postgres = new PostgreSQLContainer(PostgresContainerConfig.IMAGE);
	private final AtomicInteger sequence = new AtomicInteger(1);
	private JdbcTemplate jdbc;
	private String earlierListing;

	@BeforeAll
	void migrateAFingerprintThenThisSlice() {
		postgres.start();
		DriverManagerDataSource dataSource = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(),
				postgres.getPassword());
		jdbc = new JdbcTemplate(dataSource);

		Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").target(PREVIOUS_VERSION).load()
				.migrate();
		earlierListing = insertListing();
		jdbc.update("INSERT INTO listing_public_fingerprints (listing_id, visible, listing_row_version, evaluated_at)"
				+ " VALUES (?, true, 0, ?)", earlierListing, AT);

		Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
	}

	@AfterAll
	void stop() {
		postgres.stop();
	}

	/** The copies first: a photo does not go while its copy is on record. */
	@AfterEach
	void deleteRows() {
		jdbc.update("DELETE FROM listing_publication_photos");
		jdbc.update("DELETE FROM listing_photo_copies");
		jdbc.update("DELETE FROM listings WHERE id <> ?", earlierListing);
	}

	/** Spec 5.2 (ADR-012 decision 1, ADR-013 decision 4): neither the label nor the photo's id, and nothing in a json. */
	@Test
	void publicationPhotos_columns_exactlyTheListNoJsonb() {
		assertEquals(List.of("listing_id character varying 26 NO", "image_id character 32 NO", "position smallint - NO",
						"is_cover boolean - NO", "caption character varying 100 YES", "captured_on date - NO",
						"preview_width integer - NO", "preview_height integer - NO", "thumbnail_width integer - NO",
						"thumbnail_height integer - NO"),
				columnsOf("listing_publication_photos"));
	}

	@Test
	void photoCopies_columns_theTableOfTheSpec() {
		assertEquals(List.of("image_id character 32 NO", "photo_id character varying 26 NO",
						"listing_id character varying 26 NO", "state character varying 10 NO", "attempt_no smallint - NO",
						"due_at timestamp with time zone - NO", "lease_token character 26 YES",
						"lease_until timestamp with time zone - YES", "live_at timestamp with time zone - YES",
						"removing_at timestamp with time zone - YES", "first_pass_at timestamp with time zone - YES",
						"pass_due_at timestamp with time zone - YES", "removal_failures integer - NO",
						"last_error_code character varying 40 YES", "gone_at timestamp with time zone - YES",
						"created_at timestamp with time zone - NO"),
				columnsOf("listing_photo_copies"));
	}

	@Test
	void copyFailures_columns_theTableOfTheSpec() {
		assertEquals(List.of("photo_id character varying 26 NO", "listing_id character varying 26 NO",
						"code character varying 40 NO", "attempts smallint - NO", "failed_at timestamp with time zone - NO"),
				columnsOf("listing_photo_copy_failures"));
	}

	/** The id generator reads the highest BIGINT id of every table with one at each start; none of these may join it. */
	@Test
	void newTables_haveNoBigintId() {
		assertEquals(List.of(), jdbc.queryForList("SELECT table_name FROM information_schema.columns WHERE table_schema ="
				+ " current_schema() AND column_name = 'id' AND data_type = 'bigint' AND table_name IN"
				+ " ('listing_photo_copies', 'listing_photo_copy_failures', 'listing_publication_photos')", String.class));
	}

	@Test
	void photoCopies_stateWithoutItsColumns_refused() {
		Map<String, Object> copying = copy(insertPhoto());
		Map<String, Object> live = with(copying, values("state", "LIVE", "lease_token", TOKEN, "lease_until", LATER, "live_at",
				AT));
		Map<String, Object> abandoned = with(copying, values("state", "REMOVING", "removing_at", AT, "pass_due_at", AT));
		Map<String, Object> removed = with(live, values("state", "REMOVING", "removing_at", AT));
		Map<String, Object> gone = with(removed, values("state", "GONE", "gone_at", LATER));

		assertAll("the rows that fit",
				() -> assertAccepted(copying),
				() -> assertAccepted(with(copying, values("lease_token", TOKEN, "lease_until", LATER))),
				() -> assertAccepted(live),
				() -> assertAccepted(abandoned),
				() -> assertAccepted(with(abandoned, values("first_pass_at", LATER))),
				() -> assertAccepted(removed),
				() -> assertAccepted(gone),
				() -> assertAccepted(with(gone, values("live_at", null, "first_pass_at", AT))));
		assertAll("one condition broken in each",
				() -> assertStateRefused(with(copying, values("live_at", AT)), "COPYING, live"),
				() -> assertStateRefused(with(copying, values("removing_at", AT)), "COPYING, being removed"),
				() -> assertStateRefused(with(copying, values("first_pass_at", AT)), "COPYING, passed"),
				() -> assertStateRefused(with(copying, values("pass_due_at", AT)), "COPYING, pass due"),
				() -> assertStateRefused(with(copying, values("gone_at", AT)), "COPYING, gone"),
				() -> assertStateRefused(with(live, values("live_at", null)), "LIVE without its time"),
				() -> assertStateRefused(with(live, values("lease_token", null, "lease_until", null)), "LIVE, never claimed"),
				() -> assertStateRefused(with(live, values("removing_at", AT)), "LIVE, being removed"),
				() -> assertStateRefused(with(live, values("first_pass_at", AT)), "LIVE, passed"),
				() -> assertStateRefused(with(live, values("pass_due_at", AT)), "LIVE, pass due"),
				() -> assertStateRefused(with(live, values("gone_at", AT)), "LIVE, gone"),
				() -> assertStateRefused(with(abandoned, values("removing_at", null)), "REMOVING without its time"),
				() -> assertStateRefused(with(abandoned, values("gone_at", AT)), "REMOVING, gone"),
				() -> assertStateRefused(with(abandoned, values("pass_due_at", null)), "never live and no pass due"),
				() -> assertStateRefused(with(removed, values("pass_due_at", AT)), "was live and a pass due"),
				() -> assertStateRefused(with(removed, values("first_pass_at", AT)), "was live and passed"),
				() -> assertStateRefused(with(gone, values("removing_at", null)), "GONE, never removed"),
				() -> assertStateRefused(with(gone, values("gone_at", null)), "GONE without its time"),
				() -> assertStateRefused(with(gone, values("pass_due_at", AT)), "GONE, pass due"),
				() -> assertStateRefused(with(copying, values("state", "COPIED")), "another word"));
	}

	@Test
	void photoCopies_valueOutsideItsBounds_refusedByName() {
		Map<String, Object> copying = copy(insertPhoto());

		assertAll(
				() -> assertEquals("ck_listing_photo_copies_image_id",
						refusalOf(with(copying, values("image_id", "A".repeat(32))))),
				() -> assertEquals("ck_listing_photo_copies_image_id",
						refusalOf(with(copying, values("image_id", "a".repeat(31))))),
				() -> assertEquals("ck_listing_photo_copies_attempt_no", refusalOf(with(copying, values("attempt_no", 0)))),
				() -> assertEquals("ck_listing_photo_copies_attempt_no", refusalOf(with(copying, values("attempt_no", 7)))),
				() -> assertEquals("ck_listing_photo_copies_lease", refusalOf(with(copying, values("lease_token", TOKEN)))),
				() -> assertEquals("ck_listing_photo_copies_lease", refusalOf(with(copying, values("lease_until", LATER)))),
				() -> assertEquals("ck_listing_photo_copies_removal_failures",
						refusalOf(with(copying, values("removal_failures", -1)))),
				() -> assertEquals("ck_listing_photo_copies_last_error_code",
						refusalOf(with(copying, values("last_error_code", "store: bucket x")))));
	}

	@Test
	void photoCopies_secondActiveOfAPhoto_refused() {
		String photo = insertPhoto();
		insert("listing_photo_copies", live(photo));

		assertEquals("uq_listing_photo_copies_active", refusalOf(copy(photo)));

		assertAccepted(with(copy(photo), values("state", "REMOVING", "removing_at", AT, "pass_due_at", AT)));
		assertAccepted(with(live(photo), values("state", "GONE", "removing_at", AT, "gone_at", LATER)));
	}

	/** Spec 5.2: the photo's row does not go while the record of its public copy would go with it. */
	@Test
	void photoCopies_photoDeleted_refused() {
		String photo = insertPhoto();
		insert("listing_photo_copies", with(live(photo), values("state", "GONE", "removing_at", AT, "gone_at", LATER)));

		assertEquals("fk_listing_photo_copies_photo",
				nameOf(() -> jdbc.update("DELETE FROM listing_photos WHERE id = ?", photo)));
		assertEquals("fk_listing_photo_copies_photo", refusalOf(with(copy(photo), values("listing_id", earlierListing))),
				"a copy names its photo's own listing");
	}

	@Test
	void copyFailures_photoDeleted_goesWithIt() {
		String photo = insertPhoto();
		insert("listing_photo_copy_failures", failure(photo));

		assertEquals("ck_listing_photo_copy_failures_code", nameOf(() -> insert("listing_photo_copy_failures",
				with(failure(insertPhoto()), values("code", "no such key")))));
		jdbc.update("DELETE FROM listing_photos WHERE id = ?", photo);

		assertEquals(0, count("listing_photo_copy_failures", "photo_id", photo));
	}

	@Test
	void publicationPhotos_place21OrSecondCover_refused() {
		Map<String, Object> cover = imageRow(20, true);
		String listing = String.valueOf(cover.get("listing_id"));
		insert("listing_publication_photos", cover);
		Map<String, Object> second = with(imageRow(1, false), values("listing_id", listing));

		assertAll(
				() -> assertEquals("ck_listing_publication_photos_position", imageRefusal(second, "position", 21)),
				() -> assertEquals("ck_listing_publication_photos_position", imageRefusal(second, "position", 0)),
				() -> assertEquals("uq_listing_publication_photos_cover", imageRefusal(second, "is_cover", true)),
				() -> assertEquals("listing_publication_photos_pkey", imageRefusal(second, "position", 20)),
				() -> assertEquals("uq_listing_publication_photos_image",
						imageRefusal(second, "image_id", cover.get("image_id"))),
				() -> assertEquals("fk_listing_publication_photos_copy", imageRefusal(second, "image_id", "0".repeat(32))),
				() -> assertEquals("ck_listing_publication_photos_caption", imageRefusal(second, "caption", "")),
				() -> assertEquals("ck_listing_publication_photos_preview", imageRefusal(second, "preview_width", 1601)),
				() -> assertEquals("ck_listing_publication_photos_preview", imageRefusal(second, "preview_height", 0)),
				() -> assertEquals("ck_listing_publication_photos_thumbnail", imageRefusal(second, "thumbnail_width", 0)),
				() -> assertEquals("ck_listing_publication_photos_thumbnail", imageRefusal(second, "thumbnail_height", 401)));
		assertNull(nameOf(() -> insert("listing_publication_photos", second)));
	}

	@Test
	void publicationPhotos_publicationDeleted_goWithIt() {
		Map<String, Object> row = imageRow(1, true);
		insert("listing_publication_photos", row);

		jdbc.update("DELETE FROM listing_publications WHERE listing_id = ?", row.get("listing_id"));

		assertEquals(0, count("listing_publication_photos", "listing_id", row.get("listing_id")));
		assertEquals(1, count("listing_photo_copies", "image_id", row.get("image_id")), "the record of the copy stays");
	}

	/** Spec 5.2: a fingerprint of the release before, and one it writes after the migration, had no photo. */
	@Test
	void fingerprints_existingRow_noPhotos() {
		assertEquals(Map.of("interior_photos", false, "exterior_photos", false), jdbc.queryForMap(
				"SELECT interior_photos, exterior_photos FROM listing_public_fingerprints WHERE listing_id = ?", earlierListing));

		String listing = insertListing();
		jdbc.update("INSERT INTO listing_public_fingerprints (listing_id, visible, listing_row_version, evaluated_at)"
				+ " VALUES (?, true, 0, ?)", listing, AT);
		assertEquals(Map.of("interior_photos", false, "exterior_photos", false), jdbc.queryForMap(
				"SELECT interior_photos, exterior_photos FROM listing_public_fingerprints WHERE listing_id = ?", listing));
	}

	/** The indexes of spec 5.2, and every constraint and index valid. */
	@Test
	void indexesAndConstraints_thoseOfTheSpec_allValid() {
		assertEquals(List.of("idx_listing_photo_copies_due (due_at, image_id) WHERE ((state)::text = 'COPYING'::text)",
						"idx_listing_photo_copies_listing (listing_id)",
						"idx_listing_photo_copies_pass (pass_due_at, image_id) WHERE (((state)::text = 'REMOVING'::text)"
								+ " AND (live_at IS NULL))",
						"idx_listing_photo_copies_photo (photo_id, listing_id)", "listing_photo_copies_pkey (image_id)",
						"uq_listing_photo_copies_active (photo_id) WHERE ((state)::text = ANY ((ARRAY['COPYING'::character"
								+ " varying, 'LIVE'::character varying])::text[]))"),
				indexesOf("listing_photo_copies"));
		assertEquals(List.of("idx_listing_photo_copy_failures_photo (photo_id, listing_id)",
				"listing_photo_copy_failures_pkey (photo_id)"), indexesOf("listing_photo_copy_failures"));
		assertEquals(List.of("listing_publication_photos_pkey (listing_id, \"position\")",
						"uq_listing_publication_photos_cover (listing_id) WHERE is_cover",
						"uq_listing_publication_photos_image (image_id)"),
				indexesOf("listing_publication_photos"));
		assertEquals(List.of(), jdbc.queryForList(
				"SELECT conname FROM pg_constraint WHERE NOT convalidated AND conrelid IN " + TABLES, String.class));
		assertEquals(List.of(), jdbc.queryForList("SELECT indexrelid::regclass::text FROM pg_index WHERE"
				+ " NOT (indisvalid AND indisready) AND indrelid IN " + TABLES, String.class));
	}

	/** flyway.md: every file waits a bounded time for its lock. */
	@Test
	void migrations_eachFile_setsLockTimeoutFirst() throws IOException {
		for (String migration : MIGRATIONS) {
			try (InputStream in = getClass().getClassLoader().getResourceAsStream("db/migration/" + migration)) {
				assertNotNull(in, migration);
				assertEquals("SET LOCAL lock_timeout = '5s';",
						new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().map(String::strip)
								.filter(line -> !line.isEmpty() && !line.startsWith("--")).findFirst().orElse(""), migration);
			}
		}
	}

	private void assertStateRefused(Map<String, Object> row, String what) {
		assertEquals("ck_listing_photo_copies_state", refusalOf(row), what);
	}

	/** Writes the row under an image id of its own and takes it back, so that the next case meets no active copy. */
	private void assertAccepted(Map<String, Object> row) {
		Map<String, Object> own = with(row, values("image_id", imageId()));
		assertNull(nameOf(() -> insert("listing_photo_copies", own)));
		jdbc.update("DELETE FROM listing_photo_copies WHERE image_id = ?", own.get("image_id"));
	}

	/** The name of the constraint that refused the copy, or null when it was accepted. */
	private String refusalOf(Map<String, Object> copy) {
		return nameOf(() -> insert("listing_photo_copies", copy));
	}

	private String imageRefusal(Map<String, Object> row, String column, Object value) {
		return nameOf(() -> insert("listing_publication_photos", with(row, values(column, value))));
	}

	/** An attempt nobody claimed yet. */
	private Map<String, Object> copy(String photo) {
		return values("image_id", imageId(), "photo_id", photo, "listing_id",
				jdbc.queryForObject("SELECT listing_id FROM listing_photos WHERE id = ?", String.class, photo), "state",
				"COPYING", "attempt_no", 1, "due_at", AT, "created_at", AT);
	}

	private Map<String, Object> live(String photo) {
		return with(copy(photo), values("state", "LIVE", "lease_token", TOKEN, "lease_until", LATER, "live_at", AT));
	}

	private Map<String, Object> failure(String photo) {
		return values("photo_id", photo, "listing_id",
				jdbc.queryForObject("SELECT listing_id FROM listing_photos WHERE id = ?", String.class, photo), "code",
				"SOURCE_MISSING", "attempts", 1, "failed_at", AT);
	}

	/** An image row of a new publication, whose live copy is written. */
	private Map<String, Object> imageRow(int position, boolean cover) {
		Map<String, Object> copy = live(insertPhoto());
		insert("listing_photo_copies", copy);
		insertPublication(String.valueOf(copy.get("listing_id")));
		return values("listing_id", copy.get("listing_id"), "image_id", copy.get("image_id"), "position", position,
				"is_cover", cover, "caption", null, "captured_on", Date.valueOf(LocalDate.of(2026, 12, 20)), "preview_width",
				1600, "preview_height", 1200, "thumbnail_width", 400, "thumbnail_height", 300);
	}

	private List<String> columnsOf(String table) {
		return jdbc.queryForList("SELECT column_name || ' ' || data_type || ' '"
				+ " || coalesce(character_maximum_length::text, '-') || ' ' || is_nullable"
				+ " FROM information_schema.columns WHERE table_schema = current_schema()"
				+ " AND table_name = ? ORDER BY ordinal_position", String.class, table);
	}

	private List<String> indexesOf(String table) {
		return jdbc.queryForList("SELECT indexname || ' ' || substring(indexdef from 'USING btree (.*)$') FROM pg_indexes"
				+ " WHERE schemaname = current_schema() AND tablename = ? ORDER BY indexname", String.class, table);
	}

	private int count(String table, String column, Object value) {
		return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + column + " = ?", Integer.class, value);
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

	private static Map<String, Object> values(Object... pairs) {
		Map<String, Object> row = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			row.put((String) pairs[i], pairs[i + 1]);
		}
		return row;
	}

	private static Map<String, Object> with(Map<String, Object> row, Map<String, Object> changes) {
		Map<String, Object> changed = new LinkedHashMap<>(row);
		changed.putAll(changes);
		return changed;
	}

	/** A photo whose file never came, in a listing of its own. */
	private String insertPhoto() {
		String photo = id();
		insert("listing_photos", values("id", photo, "listing_id", insertListing(), "uploaded_by", SALE, "upload_key", id(),
				"photographer_id", SALE, "captured_on", Date.valueOf(LocalDate.of(2026, 12, 20)), "space_label", "BEDROOM",
				"taken_at_unit", true, "unit_unoccupied", true, "taken_while_permitted", true, "size_bytes", 1000,
				"content_sha256", "0".repeat(64), "status", "AWAITING_CONTENT", "created_at", AT, "upload_deadline", LATER));
		return photo;
	}

	private void insertPublication(String listingId) {
		Map<String, Object> row = values("listing_id", listingId, "code",
				jdbc.queryForObject("SELECT code FROM listings WHERE id = ?", String.class, listingId), "transaction_type",
				"LONG_TERM_RENT", "property_type", "HOUSE", "bedrooms", 1, "bathrooms", 1, "area_sqm", 20.0, "monthly_rent",
				8_000_000, "deposit_basis", "MONTHS", "deposit_months", 2, "minimum_term_months", 6, "payment_period_months", 1,
				"title", "Phòng trọ mới, sạch sẽ gần chợ Hàn", "description", "Phòng rộng.", "went_live_at", AT, "unit_id",
				id(), "agreement_id", id(), "terms_digest", "0".repeat(64), "row_version", 0);
		new ArrayList<>(List.of("air_conditioner", "water_heater", "fridge", "balcony", "elevator", "motorbike_parking",
				"car_parking", "internet", "no_shared_landlord")).forEach(feature -> row.put("feature_" + feature, false));
		insert("listing_publications", row);
	}

	private String insertListing() {
		String listing = id();
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
				+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, 'PUBLISHED', ?, ?, ?)", listing, code(),
				id(), id(), SALE, AT, AT);
		return listing;
	}

	private String id() {
		return String.format("01PHOCOP%018d", sequence.getAndIncrement());
	}

	private String imageId() {
		return String.format("%032x", sequence.getAndIncrement());
	}

	/** A listing code no other row of this database holds: TD-PCPY- and four letters of the sequence. */
	private String code() {
		int n = sequence.getAndIncrement();
		StringBuilder suffix = new StringBuilder();
		for (int digit = 0; digit < 4; digit++) {
			suffix.insert(0, CODE_ALPHABET.charAt(n % CODE_ALPHABET.length()));
			n /= CODE_ALPHABET.length();
		}
		return "TD-PCPY-" + suffix;
	}
}
