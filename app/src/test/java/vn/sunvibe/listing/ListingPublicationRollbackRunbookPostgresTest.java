package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The rollback runbook of listing-publish E06-S7 (spec R-7, E06S7-D19; SV-339 item 3) in scripts/ops/README.md section
 * 7: the statements it gives, as written there, on a PostgreSQL holding publications with fee rows and outbox rows of
 * the {@code listing-unit-advertising} consumer. The deletes empty the publication tables and remove only the DEAD rows
 * of that consumer, and the check it gives answers zero afterwards (and does not before). Without Spring; needs Docker,
 * like {@code FlywayPostgresMigrationTest}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingPublicationRollbackRunbookPostgresTest {

	/** The statements of scripts/ops/README.md section 7 "The public read after a rollback", as written there. */
	private static final String RUNBOOK_DELETE_PUBLICATIONS = "DELETE FROM listing_publications";
	private static final String RUNBOOK_DELETE_DEAD_ROWS = "DELETE FROM outbox_events WHERE status = 'DEAD'"
			+ " AND consumer = 'listing-unit-advertising'";
	private static final String RUNBOOK_CHECK = "SELECT (SELECT count(*) FROM listing_publications) AS publications,"
			+ " (SELECT count(*) FROM listing_publication_fees) AS fees, (SELECT count(*) FROM outbox_events WHERE status ="
			+ " 'DEAD' AND consumer = 'listing-unit-advertising') AS dead_rows";
	/** What the runbook names besides its SQL. */
	private static final List<String> RUNBOOK_NAMES = List.of("The public read after a rollback",
			"scripts/ops/outbox-requeue-dead-consumer.sql", "scripts/ops/outbox-dead-list.sql", "NO_CONSUMER");

	private static final String CONSUMER = "listing-unit-advertising";
	private static final String SALE = "01RBKRBSALE00000000000001";
	private static final String CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";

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

	/** The runbook text in the file holds each statement and name above (whitespace as one space, as it wraps). */
	@Test
	void readme_section7_holdsTheRollbackStatementsAsWrittenHere() throws IOException {
		String readme = normalized(Files.readString(readmePath(), StandardCharsets.UTF_8));

		for (String needed : List.of(RUNBOOK_DELETE_PUBLICATIONS, RUNBOOK_DELETE_DEAD_ROWS, RUNBOOK_CHECK)) {
			assertTrue(readme.contains(needed), "scripts/ops/README.md lacks: " + needed);
		}
		for (String name : RUNBOOK_NAMES) {
			assertTrue(readme.contains(name), "scripts/ops/README.md lacks: " + name);
		}
	}

	/** Two publications (three fee rows), DEAD, PENDING and DONE rows of the consumer, a DEAD row of another one. */
	@Test
	void runbookStatements_clearPublicationsAndOnlyTheConsumersDeadRows_checkAnswersZero() {
		String first = insertListingWithPublication();
		String second = insertListingWithPublication();
		insertFee(first, 1);
		insertFee(first, 2);
		insertFee(second, 1);
		insertOutbox(CONSUMER, "DEAD");
		insertOutbox(CONSUMER, "DEAD");
		insertOutbox(CONSUMER, "PENDING");
		insertOutbox(CONSUMER, "DONE");
		insertOutbox("other-consumer", "DEAD");

		Map<String, Object> before = jdbc.queryForMap(RUNBOOK_CHECK);

		jdbc.update(RUNBOOK_DELETE_PUBLICATIONS);
		jdbc.update(RUNBOOK_DELETE_DEAD_ROWS);

		assertEquals(List.of(2L, 3L, 2L),
				List.of(before.get("publications"), before.get("fees"), before.get("dead_rows")));
		assertEquals(List.of(0L, 0L, 0L), List.of(jdbc.queryForMap(RUNBOOK_CHECK).get("publications"),
				jdbc.queryForMap(RUNBOOK_CHECK).get("fees"), jdbc.queryForMap(RUNBOOK_CHECK).get("dead_rows")));
		// the listings stay; only the consumer's DEAD rows go, the other statuses and the other consumer stay
		assertEquals(2, count("SELECT count(*) FROM listings WHERE id IN (?, ?)", first, second));
		assertEquals(List.of("PENDING", "DONE"), jdbc.queryForList(
				"SELECT status FROM outbox_events WHERE consumer = ? ORDER BY id", String.class, CONSUMER));
		assertEquals(1, count("SELECT count(*) FROM outbox_events WHERE consumer = 'other-consumer'"
				+ " AND status = 'DEAD'"));
	}

	private static Path readmePath() {
		Path fromModule = Path.of("..", "scripts", "ops", "README.md");
		return Files.exists(fromModule) ? fromModule : Path.of("scripts", "ops", "README.md");
	}

	private static String normalized(String text) {
		return text.replaceAll("\\s+", " ");
	}

	private String insertListingWithPublication() {
		String listing = id();
		Timestamp now = Timestamp.from(Instant.now());
		String code = code();
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
				+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, 'PUBLISHED', ?, ?, ?)", listing, code,
				id(), id(), SALE, now, now);
		jdbc.update("INSERT INTO listing_publications (listing_id, code, transaction_type, property_type, bedrooms,"
				+ " bathrooms, area_sqm, monthly_rent, deposit_basis, deposit_months, minimum_term_months,"
				+ " payment_period_months, title, description, feature_air_conditioner, feature_water_heater,"
				+ " feature_fridge, feature_balcony, feature_elevator, feature_motorbike_parking, feature_car_parking,"
				+ " feature_internet, feature_no_shared_landlord, went_live_at, unit_id, agreement_id, terms_digest,"
				+ " row_version) VALUES (?, ?, 'LONG_TERM_RENT', 'HOUSE', 1, 1, 20.0, 8000000, 'MONTHS', 2, 6, 1,"
				+ " 'Phòng trọ', 'Phòng rộng.', false, false, false, false, false, false, false, false, false, ?, ?, ?,"
				+ " ?, 0)", listing, code, now, id(), id(), "0".repeat(64));
		return listing;
	}

	private void insertFee(String listingId, int feeNo) {
		jdbc.update("INSERT INTO listing_publication_fees (listing_id, fee_no, name, basis, amount, charge_unit)"
				+ " VALUES (?, ?, 'Điện', 'AMOUNT', 3500, 'PER_KWH')", listingId, feeNo);
	}

	private void insertOutbox(String consumer, String status) {
		long number = sequence.getAndIncrement();
		jdbc.update("INSERT INTO outbox_events (id, event_id, event_type, event_version, consumer, source_module,"
				+ " aggregate_type, aggregate_id, payload, occurred_at, status, attempts, next_attempt_at)"
				+ " VALUES (?, ?, 'test.event', 1, ?, 'test', 'unit', ?, '{}'::jsonb, now(), ?, 0, now())", number, number,
				consumer, id(), status);
	}

	private int count(String sql, Object... args) {
		return jdbc.queryForObject(sql, Integer.class, args);
	}

	private String id() {
		return String.format("01RBKRB%019d", sequence.getAndIncrement());
	}

	/** A listing code no other row of this database holds: TD-RBKR- and four letters of the sequence. */
	private String code() {
		int n = sequence.getAndIncrement();
		StringBuilder suffix = new StringBuilder();
		for (int digit = 0; digit < 4; digit++) {
			suffix.insert(0, CODE_ALPHABET.charAt(n % CODE_ALPHABET.length()));
			n /= CODE_ALPHABET.length();
		}
		return "TD-RBKR-" + suffix;
	}
}
