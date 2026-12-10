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
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import vn.sunvibe.PostgresContainerConfig;

/**
 * The report table of listing-detail E07-S2 (spec 4.2, E07S2-D6, D18, D19) on PostgreSQL, migrated by Flyway to the
 * latest version: its columns, types and nullability, each CHECK refusing its row by name, the foreign key that takes
 * a deleted listing's reports with it, the repeat index, every constraint validated, and the bounded lock wait. The
 * annotations are those of {@link ListingStopPersistencePostgresTest}, so this class shares its context and its database,
 * which that context's Flyway migrated to the latest version, and starts no server of its own (each one more is a
 * container start and a full migration in the CI build). Every assertion reads {@code listing_reports} or the rows this
 * class wrote; its listings go after each test, their reports by the cascade. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingReportMigrationPostgresTest {

	private static final String MIGRATION = "V202612091000__create_listing_reports.sql";
	private static final String CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
	private static final Pattern CONSTRAINT_NAME = Pattern.compile("constraint \"([^\"]+)\"");
	private static final String SALE = "01REPMIGSALE00000000000001";
	private static final Timestamp AT = Timestamp.from(Instant.parse("2026-12-09T03:00:00Z"));

	@Autowired
	private JdbcTemplate jdbc;

	private final AtomicInteger sequence = new AtomicInteger(1);
	private final List<String> created = new ArrayList<>();

	/** The listings a test wrote; their report rows go by the cascade. */
	@AfterEach
	void deleteRows() {
		for (String listing : created) {
			jdbc.update("DELETE FROM listings WHERE id = ?", listing);
		}
		created.clear();
	}

	/** Spec 4.2: the 14 columns of listing_reports, their types, lengths and nullability, in table order. */
	@Test
	void reports_columnsTypesNullability() {
		assertEquals(List.of(
						"id character varying 26 NO",
						"listing_id character varying 26 NO",
						"live_revision_no integer - YES",
						"category character varying 30 NO",
						"description character varying 1000 YES",
						"contact_type character varying 10 YES",
						"contact_value character varying 254 YES",
						"consent_notice_version character varying 40 YES",
						"consent_purpose character varying 40 YES",
						"consent_accepted_at timestamp with time zone - YES",
						"user_agent_hash character varying 64 YES",
						"ip_hash character varying 64 NO",
						"source character varying 20 NO",
						"created_at timestamp with time zone - NO"),
				jdbc.queryForList("SELECT column_name || ' ' || data_type || ' '"
						+ " || coalesce(character_maximum_length::text, '-') || ' ' || is_nullable"
						+ " FROM information_schema.columns WHERE table_schema = current_schema()"
						+ " AND table_name = 'listing_reports' ORDER BY ordinal_position", String.class));
	}

	Stream<Arguments> brokenRows() {
		return Stream.of(
				Arguments.of("ck_listing_reports_category", (UnaryOperator<ReportRow>) row -> row.category("SPAM")),
				Arguments.of("ck_listing_reports_contact_pair",
						(UnaryOperator<ReportRow>) row -> row.contact("PHONE", null)),
				Arguments.of("ck_listing_reports_contact_form",
						(UnaryOperator<ReportRow>) row -> row.contact("PHONE", "0905123456")),
				Arguments.of("ck_listing_reports_contact_form",
						(UnaryOperator<ReportRow>) row -> row.contact("EMAIL", "@b.vn")),
				Arguments.of("ck_listing_reports_consent",
						(UnaryOperator<ReportRow>) row -> row.consent(null, null, null).userAgentHash(null)),
				Arguments.of("ck_listing_reports_consent",
						(UnaryOperator<ReportRow>) row -> row.contact(null, null).userAgentHash(null)),
				Arguments.of("ck_listing_reports_user_agent_hash",
						(UnaryOperator<ReportRow>) row -> row.contact(null, null).consent(null, null, null)),
				Arguments.of("ck_listing_reports_hashes",
						(UnaryOperator<ReportRow>) row -> row.ipHash("A".repeat(64))),
				Arguments.of("ck_listing_reports_description",
						(UnaryOperator<ReportRow>) row -> row.category("OTHER").description(null)),
				Arguments.of("ck_listing_reports_live_revision",
						(UnaryOperator<ReportRow>) row -> row.liveRevisionNo(0)),
				Arguments.of("ck_listing_reports_source", (UnaryOperator<ReportRow>) row -> row.source("PHONE")));
	}

	/** Spec 4.2, plan E07S2-P10: each CHECK refuses the row that breaks it, by its name; the row unbroken is taken. */
	@ParameterizedTest
	@MethodSource("brokenRows")
	void reports_eachCheck_refusesItsRow(String constraint, UnaryOperator<ReportRow> breakIt) {
		String listing = insertListing();

		assertEquals(constraint, nameOf(() -> insertReport(breakIt.apply(ReportRow.valid(listing)))));
		assertNull(nameOf(() -> insertReport(ReportRow.valid(listing))));
	}

	/** E07S2-D19: the foreign key references listings and deletes with it. */
	@Test
	void reports_foreignKey_cascadeDelete() {
		assertEquals("listings c", jdbc.queryForObject("SELECT confrelid::regclass::text || ' ' || confdeltype::text"
				+ " FROM pg_constraint WHERE conname = 'fk_listing_reports_listing'", String.class));
	}

	/** E07S2-D19: a deleted listing takes its report rows with it (the cascade the clean-ups and the seed rely on). */
	@Test
	void listingDeleted_reportRowsGo() {
		String listing = insertListing();
		insertReport(ReportRow.valid(listing));
		insertReport(ReportRow.valid(listing).category("ALREADY_RENTED"));

		jdbc.update("DELETE FROM listings WHERE id = ?", listing);

		assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM listing_reports WHERE listing_id = ?", Integer.class,
				listing));
	}

	/** E07S2-D6, spec 4.2: the repeat index over the absorber's key and time, which also serves the foreign key. */
	@Test
	void reports_repeatIndex_presentAndValid() {
		assertEquals(List.of("idx_listing_reports_repeat (listing_id, category, ip_hash, created_at) true true",
						"listing_reports_pkey (id) true true"),
				jdbc.queryForList("SELECT c.relname || ' ' || substring(pg_get_indexdef(c.oid) from '\\(.*\\)$') || ' '"
						+ " || i.indisvalid || ' ' || i.indisready FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid"
						+ " WHERE i.indrelid = 'listing_reports'::regclass ORDER BY c.relname", String.class));
	}

	/** Spec 4.2: every constraint of the new, empty table is created valid. */
	@Test
	void reports_constraints_allValidated() {
		assertEquals(Set.of("listing_reports_pkey", "fk_listing_reports_listing", "ck_listing_reports_live_revision",
						"ck_listing_reports_category", "ck_listing_reports_contact_pair", "ck_listing_reports_contact_form",
						"ck_listing_reports_consent", "ck_listing_reports_user_agent_hash", "ck_listing_reports_hashes",
						"ck_listing_reports_description", "ck_listing_reports_source"),
				Set.copyOf(jdbc.queryForList("SELECT conname FROM pg_constraint"
						+ " WHERE conrelid = 'listing_reports'::regclass", String.class)));
		assertEquals(List.of(), jdbc.queryForList("SELECT conname FROM pg_constraint"
				+ " WHERE conrelid = 'listing_reports'::regclass AND NOT convalidated", String.class));
	}

	/** flyway.md: the file takes its foreign key's lock on the populated listings under a bounded wait. */
	@Test
	void migration_firstStatement_setsLocalLockTimeout() throws IOException {
		try (InputStream in = getClass().getClassLoader().getResourceAsStream("db/migration/" + MIGRATION)) {
			assertNotNull(in, MIGRATION);
			String firstStatement = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
					.map(String::strip)
					.filter(line -> !line.isEmpty() && !line.startsWith("--"))
					.findFirst()
					.orElse("");
			assertEquals("SET LOCAL lock_timeout = '5s';", firstStatement);
		}
	}

	private void insertReport(ReportRow row) {
		jdbc.update("INSERT INTO listing_reports (id, listing_id, live_revision_no, category, description, contact_type,"
						+ " contact_value, consent_notice_version, consent_purpose, consent_accepted_at, user_agent_hash,"
						+ " ip_hash, source, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", id(),
				row.listingId(), row.liveRevisionNo(), row.category(), row.description(), row.contactType(),
				row.contactValue(), row.noticeVersion(), row.purpose(), row.acceptedAt(), row.userAgentHash(),
				row.ipHash(), row.source(), AT);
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
		return String.format("01REPMIG%018d", sequence.getAndIncrement());
	}

	/** A listing code no other row of this database holds: TD-RPTM- and four letters of the sequence. */
	private String code() {
		int n = sequence.getAndIncrement();
		StringBuilder suffix = new StringBuilder();
		for (int digit = 0; digit < 4; digit++) {
			suffix.insert(0, CODE_ALPHABET.charAt(n % CODE_ALPHABET.length()));
			n /= CODE_ALPHABET.length();
		}
		return "TD-RPTM-" + suffix;
	}

	/** One raw report row; {@link #valid} breaks no CHECK, and each wither changes one part of it. */
	record ReportRow(String listingId, Integer liveRevisionNo, String category, String description, String contactType,
	                 String contactValue, String noticeVersion, String purpose, Timestamp acceptedAt,
	                 String userAgentHash, String ipHash, String source) {

		static ReportRow valid(String listingId) {
			return new ReportRow(listingId, 1, "WRONG_INFORMATION", null, "PHONE", "+84905123456",
					"listing-report-2026-11-14", "LISTING_REPORT_CONTACT", AT, "b".repeat(64), "a".repeat(64), "PAGE");
		}

		ReportRow category(String value) {
			return new ReportRow(listingId, liveRevisionNo, value, description, contactType, contactValue, noticeVersion,
					purpose, acceptedAt, userAgentHash, ipHash, source);
		}

		ReportRow description(String value) {
			return new ReportRow(listingId, liveRevisionNo, category, value, contactType, contactValue, noticeVersion,
					purpose, acceptedAt, userAgentHash, ipHash, source);
		}

		ReportRow contact(String type, String value) {
			return new ReportRow(listingId, liveRevisionNo, category, description, type, value, noticeVersion, purpose,
					acceptedAt, userAgentHash, ipHash, source);
		}

		ReportRow consent(String version, String purposeOrNull, Timestamp at) {
			return new ReportRow(listingId, liveRevisionNo, category, description, contactType, contactValue, version,
					purposeOrNull, at, userAgentHash, ipHash, source);
		}

		ReportRow userAgentHash(String value) {
			return new ReportRow(listingId, liveRevisionNo, category, description, contactType, contactValue, noticeVersion,
					purpose, acceptedAt, value, ipHash, source);
		}

		ReportRow ipHash(String value) {
			return new ReportRow(listingId, liveRevisionNo, category, description, contactType, contactValue, noticeVersion,
					purpose, acceptedAt, userAgentHash, value, source);
		}

		ReportRow liveRevisionNo(Integer value) {
			return new ReportRow(listingId, value, category, description, contactType, contactValue, noticeVersion,
					purpose, acceptedAt, userAgentHash, ipHash, source);
		}

		ReportRow source(String value) {
			return new ReportRow(listingId, liveRevisionNo, category, description, contactType, contactValue, noticeVersion,
					purpose, acceptedAt, userAgentHash, ipHash, value);
		}
	}
}
