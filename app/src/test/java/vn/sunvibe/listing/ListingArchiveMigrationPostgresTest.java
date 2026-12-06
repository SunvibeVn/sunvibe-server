package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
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
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The archive and takedown-handling migrations of listing-publish E06-S9 (spec E06S9-D4, D11, D17, ST-14) on a
 * PostgreSQL of their own, migrated to the latest version: every named constraint of the two record tables validated,
 * each CHECK and the primary keys refusing their row by name, the cascades from the listing and the takedown, the
 * partial index of the unarchived listings valid and ready, and a bounded lock wait first in each file. Without Spring;
 * needs Docker, like {@code FlywayPostgresMigrationTest}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingArchiveMigrationPostgresTest {

	private static final List<String> MIGRATIONS = List.of("V202611301000__create_listing_archives.sql",
			"V202611301001__create_listing_takedown_handlings.sql", "V202611301002__index_listings_unarchived.sql");
	private static final String CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
	private static final Pattern CONSTRAINT_NAME = Pattern.compile("constraint \"([^\"]+)\"");
	private static final String SALE = "01ARCHMIGSALE0000000000001";
	private static final Timestamp AT = Timestamp.from(Instant.parse("2026-11-30T03:00:00Z"));

	private final PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17.6-alpine"));
	private final AtomicInteger sequence = new AtomicInteger(1);
	private final List<String> created = new ArrayList<>();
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

	/** The listings a test wrote; their takedown, archive and handling rows go by the cascades. */
	@AfterEach
	void deleteRows() {
		for (String listing : created) {
			jdbc.update("DELETE FROM listings WHERE id = ?", listing);
		}
		created.clear();
	}

	/** E06S9-D4: the five named constraints of listing_archives validated; a deleted listing takes its archive row. */
	@Test
	void archives_constraintsValidAndCascade() {
		assertEquals(List.of("ck_listing_archives_reason_group true", "ck_listing_archives_state_before true",
						"ck_listing_archives_system true", "fk_listing_archives_listing true", "pk_listing_archives true"),
				jdbc.queryForList("SELECT conname || ' ' || convalidated FROM pg_constraint"
						+ " WHERE conrelid = 'listing_archives'::regclass ORDER BY conname", String.class));
		String listing = insertListing();
		insertArchive(listing, "UNIT_LET", SALE, "PUBLISHED");

		jdbc.update("DELETE FROM listings WHERE id = ?", listing);

		assertEquals(0, count("SELECT count(*) FROM listing_archives WHERE listing_id = ?", listing));
	}

	/** Each CHECK of listing_archives refuses its row by name; a person's and the system's rows are accepted. */
	@Test
	void archives_checksRefuseTheirRow() {
		String listing = insertListing();

		assertEquals(List.of("ck_listing_archives_reason_group", "ck_listing_archives_state_before",
						"ck_listing_archives_system", "ck_listing_archives_system"),
				Arrays.asList(nameOf(() -> insertArchive(listing, "SOLD", SALE, "PUBLISHED")),
						nameOf(() -> insertArchive(listing, "UNIT_LET", SALE, "ARCHIVED")),
						nameOf(() -> insertArchive(listing, "AGREEMENT_ENDED", SALE, "PUBLISHED")),
						nameOf(() -> insertArchive(listing, "OTHER", null, "PUBLISHED"))));
		assertNull(nameOf(() -> insertArchive(listing, "AGREEMENT_ENDED", null, "URGENTLY_UNPUBLISHED")));
		assertEquals("pk_listing_archives", nameOf(() -> insertArchive(listing, "OTHER", SALE, "PAUSED")));
	}

	/**
	 * E06S9-D11: the four named constraints of listing_takedown_handlings validated; a deleted takedown, and a deleted
	 * approving listing, each take the handling row with them.
	 */
	@Test
	void handlings_constraintsValidAndCascades() {
		assertEquals(List.of("ck_listing_takedown_handlings_revision_no true",
						"fk_listing_takedown_handlings_listing true", "fk_listing_takedown_handlings_takedown true",
						"pk_listing_takedown_handlings true"),
				jdbc.queryForList("SELECT conname || ' ' || convalidated FROM pg_constraint"
						+ " WHERE conrelid = 'listing_takedown_handlings'::regclass ORDER BY conname", String.class));
		String marked = insertListing();
		String takedown = insertTakedown(marked);
		String approving = insertListing();
		insertHandling(takedown, approving, 1);
		jdbc.update("DELETE FROM listing_takedowns WHERE id = ?", takedown);
		String otherTakedown = insertTakedown(marked);
		String otherApproving = insertListing();
		insertHandling(otherTakedown, otherApproving, 2);

		jdbc.update("DELETE FROM listings WHERE id = ?", otherApproving);

		assertEquals(List.of(0, 0), List.of(
				count("SELECT count(*) FROM listing_takedown_handlings WHERE takedown_id = ?", takedown),
				count("SELECT count(*) FROM listing_takedown_handlings WHERE takedown_id = ?", otherTakedown)));
		assertEquals(1, count("SELECT count(*) FROM listing_takedowns WHERE id = ?", otherTakedown));
	}

	/** The revision CHECK and the primary key: one handling per takedown. */
	@Test
	void handlings_checksRefuseTheirRow() {
		String takedown = insertTakedown(insertListing());
		String approving = insertListing();

		assertEquals("ck_listing_takedown_handlings_revision_no", nameOf(() -> insertHandling(takedown, approving, 0)));
		assertNull(nameOf(() -> insertHandling(takedown, approving, 1)));
		assertEquals("pk_listing_takedown_handlings", nameOf(() -> insertHandling(takedown, approving, 2)));
		assertEquals(List.of("ix_listing_takedown_handlings_listing true true",
						"pk_listing_takedown_handlings true true"),
				jdbc.queryForList("SELECT c.relname || ' ' || i.indisvalid || ' ' || i.indisready FROM pg_index i"
						+ " JOIN pg_class c ON c.oid = i.indexrelid WHERE i.indrelid = 'listing_takedown_handlings'::regclass"
						+ " ORDER BY c.relname", String.class));
	}

	/** E06S9-D17: the partial index of the unarchived listings, valid, ready and on the listings not archived. */
	@Test
	void unarchivedIndex_partialValidReady() {
		List<String> index = jdbc.queryForList("SELECT i.indisvalid || ' ' || i.indisready || ' '"
				+ " || pg_get_expr(i.indpred, i.indrelid) || ' ' || pg_get_indexdef(i.indexrelid) FROM pg_index i"
				+ " JOIN pg_class c ON c.oid = i.indexrelid WHERE c.relname = 'ix_listings_unarchived'", String.class);

		assertEquals(1, index.size(), index.toString());
		assertTrue(index.getFirst().startsWith("true true "), index.toString());
		assertTrue(index.getFirst().contains("<> 'ARCHIVED'"), index.toString());
		assertTrue(index.getFirst().contains("ON public.listings USING btree (id)"), index.toString());
	}

	/** flyway.md: each file waits at most 5 s for its locks on the populated tables. */
	@Test
	void migrations_eachFile_setsLockTimeoutFirst() throws IOException {
		for (String migration : MIGRATIONS) {
			try (InputStream in = getClass().getClassLoader().getResourceAsStream("db/migration/" + migration)) {
				assertNotNull(in, migration);
				String firstStatement = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
						.map(String::strip)
						.filter(line -> !line.isEmpty() && !line.startsWith("--"))
						.findFirst()
						.orElse("");
				assertEquals("SET LOCAL lock_timeout = '5s';", firstStatement, migration);
			}
		}
	}

	private void insertArchive(String listingId, String group, String archivedBy, String stateBefore) {
		jdbc.update("INSERT INTO listing_archives (listing_id, reason_group, note, archived_by, archived_at, state_before)"
				+ " VALUES (?, ?, NULL, ?, ?, ?)", listingId, group, archivedBy, AT, stateBefore);
	}

	private String insertTakedown(String listingId) {
		String takedown = id();
		jdbc.update("INSERT INTO listing_takedowns (id, listing_id, reason_group, note, taken_down_by, taken_down_at,"
				+ " state_before) VALUES (?, ?, 'COMPLAINT', 'Ghi chú', ?, ?, 'PUBLISHED')", takedown, listingId, SALE, AT);
		return takedown;
	}

	private void insertHandling(String takedownId, String listingId, int revisionNo) {
		jdbc.update("INSERT INTO listing_takedown_handlings (takedown_id, listing_id, revision_no, note, handled_by,"
				+ " handled_at) VALUES (?, ?, ?, 'Đã xử lý', ?, ?)", takedownId, listingId, revisionNo, SALE, AT);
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

	private int count(String sql, Object... args) {
		return jdbc.queryForObject(sql, Integer.class, args);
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

	private String id() {
		return String.format("01ARCHMIG%017d", sequence.getAndIncrement());
	}

	/** A listing code no other row of this database holds: TD-ARCM- and four letters of the sequence. */
	private String code() {
		int n = sequence.getAndIncrement();
		StringBuilder suffix = new StringBuilder();
		for (int digit = 0; digit < 4; digit++) {
			suffix.insert(0, CODE_ALPHABET.charAt(n % CODE_ALPHABET.length()));
			n /= CODE_ALPHABET.length();
		}
		return "TD-ARCM-" + suffix;
	}
}
