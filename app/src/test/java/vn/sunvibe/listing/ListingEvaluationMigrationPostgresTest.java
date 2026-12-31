package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Timestamp;
import java.time.Instant;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import vn.sunvibe.PostgresContainerConfig;

/**
 * The two tables of the listing job (listing-publish E06-S7c spec E06S7c-D11; criterion LJ-22) on a PostgreSQL of their
 * own that held a listing before them: the database is migrated to the last version before this slice, a listing is
 * inserted, then it is migrated to the latest one. The tables hold exactly the decided columns, every constraint and
 * index is valid, the CHECKs refuse their bad rows by name, and a listing's fingerprint goes with it. Without Spring;
 * needs Docker, like {@code FlywayPostgresMigrationTest}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingEvaluationMigrationPostgresTest {

	/** The last version before this slice. */
	private static final String PREVIOUS_VERSION = "202611271002";

	private static final Pattern CONSTRAINT_NAME = Pattern.compile("constraint \"([^\"]+)\"");
	private static final String CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
	private static final String SALE = "01EVALMIGSALE0000000000001";

	private final PostgreSQLContainer postgres = new PostgreSQLContainer(PostgresContainerConfig.IMAGE);
	private final AtomicInteger sequence = new AtomicInteger(1);
	private final List<String> created = new ArrayList<>();
	private JdbcTemplate jdbc;
	private String earlierListing;

	@BeforeAll
	void migrateAListingThenTheJobTables() {
		postgres.start();
		DriverManagerDataSource dataSource = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(),
				postgres.getPassword());
		jdbc = new JdbcTemplate(dataSource);

		Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").target(PREVIOUS_VERSION).load()
				.migrate();
		earlierListing = insertListing();
		// the earlier listing is not a test's own row
		created.clear();

		Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
	}

	@AfterAll
	void stop() {
		postgres.stop();
	}

	/** The rows a test wrote: its listings (their fingerprints go by the cascade), every fingerprint and lease row. */
	@AfterEach
	void deleteRows() {
		jdbc.update("DELETE FROM listing_public_fingerprints");
		jdbc.update("DELETE FROM listing_evaluation_leases");
		for (String listing : created) {
			jdbc.update("DELETE FROM listings WHERE id = ?", listing);
		}
		created.clear();
	}

	/**
	 * E06S7c-D11: the columns of each table, with their types, none nullable but the fingerprint's KT-1 date
	 * {@code visited_on} (listing-detail E07-S3 spec E07S3-D10). The two photo columns say which photos the evaluated answer
	 * could show (listing-publish E06-S14 spec 5.2).
	 */
	@Test
	void columns_exactlyTheDecidedLists() {
		List<String> fingerprints = columnsOf("listing_public_fingerprints");
		List<String> leases = columnsOf("listing_evaluation_leases");

		assertAll(
				() -> assertEquals(List.of("evaluated_at timestamp with time zone NO", "exterior_photos boolean NO",
						"interior_photos boolean NO", "listing_id character varying(26) NO",
						"listing_row_version bigint NO", "visible boolean NO", "visited_on date YES"), fingerprints),
				() -> assertEquals(List.of("lease_token character varying(36) NO", "lease_until timestamp with time zone NO",
						"name character varying(40) NO"), leases));
	}

	/** Every constraint of the two tables created valid; the only indexes are the two primary keys, valid and ready. */
	@Test
	void constraintsAndIndexes_allValidPrimaryKeysOnly() {
		List<String> constraints = jdbc.queryForList("SELECT conname || ' ' || contype::text || ' ' || convalidated::text"
				+ " FROM pg_constraint WHERE conrelid IN ('listing_public_fingerprints'::regclass,"
				+ " 'listing_evaluation_leases'::regclass) ORDER BY conname", String.class);
		List<String> indexes = jdbc.queryForList("SELECT c.relname || ' ' || (i.indisvalid AND i.indisready)::text"
				+ " FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid WHERE i.indrelid IN"
				+ " ('listing_public_fingerprints'::regclass, 'listing_evaluation_leases'::regclass) ORDER BY c.relname",
				String.class);

		assertAll(
				() -> assertEquals(List.of("ck_listing_evaluation_leases_name c true",
						"ck_listing_public_fingerprints_row_version c true", "fk_listing_public_fingerprints_listing f true",
						"listing_evaluation_leases_pkey p true", "listing_public_fingerprints_pkey p true"), constraints),
				() -> assertEquals(List.of("listing_evaluation_leases_pkey true", "listing_public_fingerprints_pkey true"),
						indexes));
	}

	/** The two CHECKs, each refusing its bad row by name. */
	@Test
	void checks_badFingerprintAndLeaseRows_refusedByName() {
		String listing = insertListing();

		assertAll(
				() -> assertEquals("ck_listing_public_fingerprints_row_version",
						refusedBy(() -> insertFingerprint(listing, -1))),
				() -> assertEquals("ck_listing_evaluation_leases_name", refusedBy(() -> insertLease("OTHER"))));
	}

	/** E06S7c-D4: a listing's fingerprint goes with the listing. */
	@Test
	void listingDeleted_fingerprintGoesWithIt() {
		insertFingerprint(earlierListing, 0);

		jdbc.update("DELETE FROM listings WHERE id = ?", earlierListing);

		assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM listing_public_fingerprints WHERE listing_id = ?",
				Integer.class, earlierListing));
	}

	private List<String> columnsOf(String table) {
		return jdbc.queryForList("SELECT column_name || ' ' || data_type"
				+ " || coalesce('(' || character_maximum_length || ')', '') || ' ' || is_nullable"
				+ " FROM information_schema.columns WHERE table_schema = current_schema() AND table_name = ?"
				+ " ORDER BY column_name", String.class, table);
	}

	private void insertFingerprint(String listingId, long rowVersion) {
		jdbc.update("INSERT INTO listing_public_fingerprints (listing_id, visible, listing_row_version, evaluated_at)"
				+ " VALUES (?, true, ?, ?)", listingId, rowVersion, Timestamp.from(Instant.now()));
	}

	private void insertLease(String name) {
		jdbc.update("INSERT INTO listing_evaluation_leases (name, lease_token, lease_until) VALUES (?, ?, ?)", name,
				"00000000-0000-0000-0000-000000000001", Timestamp.from(Instant.now()));
	}

	/** The name of the constraint whose violation refused the write. */
	private static String refusedBy(Runnable write) {
		DataIntegrityViolationException e = assertThrows(DataIntegrityViolationException.class, write::run);
		Matcher name = CONSTRAINT_NAME.matcher(String.valueOf(e.getMostSpecificCause().getMessage()));
		return name.find() ? name.group(1) : e.getMostSpecificCause().getMessage();
	}

	private String insertListing() {
		String listing = id();
		created.add(listing);
		Timestamp now = Timestamp.from(Instant.now());
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
				+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, 'PUBLISHED', ?, ?, ?)", listing, code(),
				id(), id(), SALE, now, now);
		return listing;
	}

	private String id() {
		return String.format("01EVALMIG%017d", sequence.getAndIncrement());
	}

	/** A listing code no other row of this database holds: TD-EVAL- and four letters of the sequence. */
	private String code() {
		int n = sequence.getAndIncrement();
		StringBuilder suffix = new StringBuilder();
		for (int digit = 0; digit < 4; digit++) {
			suffix.insert(0, CODE_ALPHABET.charAt(n % CODE_ALPHABET.length()));
			n /= CODE_ALPHABET.length();
		}
		return "TD-EVAL-" + suffix;
	}
}
