package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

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
 * The stop record migrations of listing-publish E06-S8 (spec E06S8-D4, ST-17) on a PostgreSQL of their own, migrated to
 * the latest version: the two tables with their columns, types and nullability, every constraint and index valid and
 * ready, each CHECK refusing its row by name, the open-record indexes refusing a second open record of a listing, and a
 * deleted listing taking its stop rows with it. Without Spring; needs Docker, like {@code FlywayPostgresMigrationTest}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingStopMigrationPostgresTest {

	private static final List<String> MIGRATIONS = List.of("V202611291000__create_listing_pauses.sql",
			"V202611291001__create_listing_takedowns.sql");
	private static final String CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
	private static final Pattern CONSTRAINT_NAME = Pattern.compile("constraint \"([^\"]+)\"");
	private static final String SALE = "01STOPMIGSALE0000000000001";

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

	/** The listings a test wrote; their stop rows go by the cascades. */
	@AfterEach
	void deleteRows() {
		for (String listing : created) {
			jdbc.update("DELETE FROM listings WHERE id = ?", listing);
		}
		created.clear();
	}

	/** E06S8-D4: the columns of listing_pauses, their types, lengths and nullability. */
	@Test
	void pauses_columnsTypesNullability() {
		assertEquals(List.of(
						"id character varying 26 NO",
						"listing_id character varying 26 NO",
						"note character varying 1000 NO",
						"paused_at timestamp with time zone - NO",
						"paused_by character varying 26 NO",
						"reason_group character varying 30 NO",
						"resumed_at timestamp with time zone - YES",
						"resumed_by character varying 26 YES"),
				columnsOf("listing_pauses"));
	}

	/** E06S8-D4: the columns of listing_takedowns, their types, lengths and nullability. */
	@Test
	void takedowns_columnsTypesNullability() {
		assertEquals(List.of(
						"id character varying 26 NO",
						"listing_id character varying 26 NO",
						"note character varying 1000 NO",
						"reason_group character varying 30 NO",
						"reinstated_at timestamp with time zone - YES",
						"reinstated_by character varying 26 YES",
						"reinstatement_note character varying 1000 YES",
						"state_before character varying 30 NO",
						"taken_down_at timestamp with time zone - NO",
						"taken_down_by character varying 26 NO"),
				columnsOf("listing_takedowns"));
	}

	/** Every constraint of the two tables validated; their indexes, the two partial unique ones included, valid and ready. */
	@Test
	void openIndexes_validAndReady() {
		assertEquals(List.of(), jdbc.queryForList("SELECT conname FROM pg_constraint WHERE conrelid IN"
				+ " ('listing_pauses'::regclass, 'listing_takedowns'::regclass) AND NOT convalidated", String.class));
		assertEquals(List.of("ix_listing_pauses_listing true true", "ix_listing_takedowns_listing true true",
						"listing_pauses_pkey true true", "listing_takedowns_pkey true true",
						"uq_listing_pauses_open true true", "uq_listing_takedowns_open true true"),
				jdbc.queryForList("SELECT c.relname || ' ' || i.indisvalid || ' ' || i.indisready FROM pg_index i"
						+ " JOIN pg_class c ON c.oid = i.indexrelid WHERE i.indrelid IN ('listing_pauses'::regclass,"
						+ " 'listing_takedowns'::regclass) ORDER BY c.relname", String.class));
		assertEquals(List.of("listing_pauses (resumed_at IS NULL)", "listing_takedowns (reinstated_at IS NULL)"),
				jdbc.queryForList("SELECT t.relname || ' ' || pg_get_expr(i.indpred, i.indrelid) FROM pg_index i"
						+ " JOIN pg_class c ON c.oid = i.indexrelid JOIN pg_class t ON t.oid = i.indrelid"
						+ " WHERE c.relname IN ('uq_listing_pauses_open', 'uq_listing_takedowns_open') AND i.indisunique"
						+ " ORDER BY t.relname", String.class));
	}

	/** Each CHECK of listing_pauses refuses its row by name. */
	@Test
	void pauses_checksRefuseTheirRow() {
		String listing = insertListing();
		Timestamp at = Timestamp.from(Instant.parse("2026-11-29T03:00:00Z"));

		assertEquals(List.of("ck_listing_pauses_reason_group", "ck_listing_pauses_resumed",
						"ck_listing_pauses_resumed", "ck_listing_pauses_resumed_after"),
				Arrays.asList(nameOf(() -> insertPause(listing, "CLOSED_FOR_GOOD", at, null, null)),
						nameOf(() -> insertPause(listing, "OTHER", at, null, Timestamp.from(at.toInstant()
								.plusSeconds(1)))),
						nameOf(() -> insertPause(listing, "OTHER", at, SALE, null)),
						nameOf(() -> insertPause(listing, "OTHER", at, SALE, Timestamp.from(at.toInstant()
								.minusSeconds(1))))));
		assertNull(nameOf(() -> insertPause(listing, "OWNER_DEFERRAL", at, SALE, at)));
	}

	/** Each CHECK of listing_takedowns refuses its row by name. */
	@Test
	void takedowns_checksRefuseTheirRow() {
		String listing = insertListing();
		Timestamp at = Timestamp.from(Instant.parse("2026-11-29T03:00:00Z"));
		Timestamp later = Timestamp.from(at.toInstant().plusSeconds(1));

		assertEquals(List.of("ck_listing_takedowns_reason_group", "ck_listing_takedowns_state_before",
						"ck_listing_takedowns_state_before", "ck_listing_takedowns_reinstated",
						"ck_listing_takedowns_reinstated", "ck_listing_takedowns_reinstated",
						"ck_listing_takedowns_reinstated_after"),
				Arrays.asList(nameOf(() -> insertTakedown(listing, "SPAM", "PUBLISHED", at, null, null, null)),
						nameOf(() -> insertTakedown(listing, "COMPLAINT", "URGENTLY_UNPUBLISHED", at, null, null, null)),
						nameOf(() -> insertTakedown(listing, "COMPLAINT", "ARCHIVED", at, null, null, null)),
						nameOf(() -> insertTakedown(listing, "COMPLAINT", "PUBLISHED", at, SALE, later, null)),
						nameOf(() -> insertTakedown(listing, "COMPLAINT", "PUBLISHED", at, SALE, null, "Đã xác minh")),
						nameOf(() -> insertTakedown(listing, "COMPLAINT", "PUBLISHED", at, null, later, "Đã xác minh")),
						nameOf(() -> insertTakedown(listing, "COMPLAINT", "PUBLISHED", at, SALE,
								Timestamp.from(at.toInstant().minusSeconds(1)), "Đã xác minh"))));
		assertNull(nameOf(() -> insertTakedown(listing, "OWNER_URGENT_REPORT", "PAUSED", at, SALE, later, "Ổn")));
	}

	/** E06S8-D4: at most one open pause and one open takedown per listing; a closed one beside an open one is accepted. */
	@Test
	void openIndexes_secondOpenRecordRefused() {
		String listing = insertListing();
		Timestamp at = Timestamp.from(Instant.parse("2026-11-29T03:00:00Z"));
		Timestamp later = Timestamp.from(at.toInstant().plusSeconds(1));
		insertPause(listing, "OTHER", at, null, null);
		insertTakedown(listing, "COMPLAINT", "PAUSED", at, null, null, null);

		assertEquals(List.of("uq_listing_pauses_open", "uq_listing_takedowns_open"),
				Arrays.asList(nameOf(() -> insertPause(listing, "CONTENT_EDIT", at, null, null)),
						nameOf(() -> insertTakedown(listing, "SUSPECTED_FRAUD", "PUBLISHED", at, null, null, null))));
		assertNull(nameOf(() -> insertPause(listing, "CONTENT_EDIT", at, SALE, later)));
		assertNull(nameOf(() -> insertTakedown(listing, "SUSPECTED_FRAUD", "PUBLISHED", at, SALE, later, "Ổn")));
		String other = insertListing();
		assertNull(nameOf(() -> insertPause(other, "OTHER", at, null, null)));
		assertNull(nameOf(() -> insertTakedown(other, "COMPLAINT", "PAUSED", at, null, null, null)));
	}

	/** E06S8-D4: a deleted listing takes its pause and takedown rows with it (the cascade the clean-ups rely on). */
	@Test
	void listingDeleted_stopRowsGo() {
		String listing = insertListing();
		Timestamp at = Timestamp.from(Instant.parse("2026-11-29T03:00:00Z"));
		insertPause(listing, "OTHER", at, null, null);
		insertTakedown(listing, "COMPLAINT", "PAUSED", at, null, null, null);

		jdbc.update("DELETE FROM listings WHERE id = ?", listing);

		assertEquals(List.of(0, 0), List.of(
				count("SELECT count(*) FROM listing_pauses WHERE listing_id = ?", listing),
				count("SELECT count(*) FROM listing_takedowns WHERE listing_id = ?", listing)));
	}

	/** flyway.md: each file takes its foreign key's lock on the populated listings under a bounded wait. */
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

	private List<String> columnsOf(String table) {
		return jdbc.queryForList("SELECT column_name || ' ' || data_type || ' '"
				+ " || coalesce(character_maximum_length::text, '-') || ' ' || is_nullable FROM information_schema.columns"
				+ " WHERE table_schema = current_schema() AND table_name = ? ORDER BY column_name", String.class, table);
	}

	private void insertPause(String listingId, String group, Timestamp pausedAt, String resumedBy, Timestamp resumedAt) {
		jdbc.update("INSERT INTO listing_pauses (id, listing_id, reason_group, note, paused_by, paused_at, resumed_by,"
				+ " resumed_at) VALUES (?, ?, ?, 'Ghi chú', ?, ?, ?, ?)", id(), listingId, group, SALE, pausedAt,
				resumedBy, resumedAt);
	}

	private void insertTakedown(String listingId, String group, String stateBefore, Timestamp takenDownAt,
	                            String reinstatedBy, Timestamp reinstatedAt, String reinstatementNote) {
		jdbc.update("INSERT INTO listing_takedowns (id, listing_id, reason_group, note, taken_down_by, taken_down_at,"
				+ " state_before, reinstated_by, reinstated_at, reinstatement_note) VALUES (?, ?, ?, 'Ghi chú', ?, ?, ?, ?,"
				+ " ?, ?)", id(), listingId, group, SALE, takenDownAt, stateBefore, reinstatedBy, reinstatedAt,
				reinstatementNote);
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
		return String.format("01STOPMIG%017d", sequence.getAndIncrement());
	}

	/** A listing code no other row of this database holds: TD-STPM- and four letters of the sequence. */
	private String code() {
		int n = sequence.getAndIncrement();
		StringBuilder suffix = new StringBuilder();
		for (int digit = 0; digit < 4; digit++) {
			suffix.insert(0, CODE_ALPHABET.charAt(n % CODE_ALPHABET.length()));
			n /= CODE_ALPHABET.length();
		}
		return "TD-STPM-" + suffix;
	}
}
