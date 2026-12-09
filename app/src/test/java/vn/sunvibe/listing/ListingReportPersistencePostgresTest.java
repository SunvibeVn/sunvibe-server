package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.report.ListingReport;
import vn.sunvibe.listing.core.domain.model.report.ListingReportCategory;
import vn.sunvibe.listing.core.domain.model.report.ListingReportConsent;
import vn.sunvibe.listing.core.domain.model.report.ListingReportContent;
import vn.sunvibe.listing.core.domain.repository.ListingReportDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ReportedListing;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The report's persistence on a real PostgreSQL (listing-detail E07-S2 spec E07S2-D6, D7; plan E07S2-P6): the reported
 * listing found by its code with the number of its live revision, one row per stored report with every column, and the
 * repeat absorber's lock, EXISTS and insert inside the caller's transaction, refused without one. The annotations are
 * those of {@link ListingStopPersistencePostgresTest}, so this class shares its context; its listings are seeded by SQL
 * first (testing.md), times from the JVM clock, and its reports go with its listings by the cascade. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingReportPersistencePostgresTest {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final String TITLE = "Phòng trọ mới gần chợ Hải Châu";
	private static final String DESCRIPTION = "Người đăng yêu cầu chuyển tiền cọc trước khi xem phòng.";
	private static final String ADDRESS_HASH = "a".repeat(64);
	private static final String OTHER_ADDRESS_HASH = "c".repeat(64);
	private static final String BROWSER_HASH = "b".repeat(64);
	private static final Duration WINDOW = Duration.ofHours(24);

	@Autowired
	private ListingReportDomainRepository reports;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private IdGenerator<String> ids;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private final List<String> created = new ArrayList<>();

	@AfterEach
	void deleteRows() {
		for (String id : created) {
			jdbc.update("DELETE FROM listing_revision_fees WHERE revision_id IN"
					+ " (SELECT id FROM listing_revisions WHERE listing_id = ?)", id);
			jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", id);
			// Its reports go by the cascade of fk_listing_reports_listing
			jdbc.update("DELETE FROM listings WHERE id = ?", id);
		}
		created.clear();
	}

	/** E07S2-D7: the listing of the code, with the number of its Live revision, not of its open Draft. */
	@Test
	void findReportedListing_liveRevision_itsNumber() {
		Fixture listing = insertListingRow("PUBLISHED");
		insertLive(listing.id(), 1);
		insertDraft(listing.id(), 2);

		assertEquals(Optional.of(new ReportedListing(listing.id(), 1)), reports.findReportedListing(listing.code()));
	}

	/** E07S2-D7: a listing that has no Live revision is still found, with no number. */
	@Test
	void findReportedListing_noLiveRevision_nullNumber() {
		Fixture listing = insertListingRow("UNPUBLISHED");
		insertDraft(listing.id(), 1);

		assertEquals(Optional.of(new ReportedListing(listing.id(), null)), reports.findReportedListing(listing.code()));
	}

	@Test
	void findReportedListing_unknownCode_empty() {
		insertListingRow("PUBLISHED");

		assertEquals(Optional.empty(), reports.findReportedListing(ListingCode.draw(RANDOM).value()));
	}

	/** E07S2-D6, D18: each of the 14 columns holds the report's value; the two times are apart, so no swap passes. */
	@Test
	void addUnlessRepeated_firstReport_storedEveryColumn() {
		Fixture listing = insertListingRow("PUBLISHED");
		Instant consentedAt = now().minusSeconds(5);
		Instant createdAt = consentedAt.plusSeconds(2);
		ListingReportContent content = ListingReportContent.of(ListingReportCategory.SUSPECTED_SCAM, DESCRIPTION,
				"0905 123 456", true, ListingReportConsent.CURRENT_NOTICE_VERSION, consentedAt);
		ListingReport report = ListingReport.create(ids.generateId(), listing.id(), 2, content, ADDRESS_HASH,
				BROWSER_HASH, createdAt);

		boolean stored = tx(() -> reports.addUnlessRepeated(report, createdAt.minus(WINDOW)));

		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM listing_reports WHERE id = ?", report.id());
		assertAll(
				() -> assertTrue(stored),
				() -> assertEquals(14, row.size()),
				() -> assertEquals(report.id(), row.get("id")),
				() -> assertEquals(listing.id(), row.get("listing_id")),
				() -> assertEquals(2, row.get("live_revision_no")),
				() -> assertEquals("SUSPECTED_SCAM", row.get("category")),
				() -> assertEquals(DESCRIPTION, row.get("description")),
				() -> assertEquals("PHONE", row.get("contact_type")),
				() -> assertEquals("+84905123456", row.get("contact_value")),
				() -> assertEquals("listing-report-2026-11-14", row.get("consent_notice_version")),
				() -> assertEquals("LISTING_REPORT_CONTACT", row.get("consent_purpose")),
				() -> assertEquals(consentedAt, instant(row, "consent_accepted_at")),
				() -> assertEquals(BROWSER_HASH, row.get("user_agent_hash")),
				() -> assertEquals(ADDRESS_HASH, row.get("ip_hash")),
				() -> assertEquals("PAGE", row.get("source")),
				() -> assertEquals(createdAt, instant(row, "created_at")));
	}

	/** E07S2-D6: the same listing, category and address hash within the window is absorbed; one row stays. */
	@Test
	void addUnlessRepeated_sameKeyWithinWindow_absorbed() {
		Fixture listing = insertListingRow("PUBLISHED");
		Instant firstAt = now().minusSeconds(60);
		ListingReport first = report(listing.id(), ListingReportCategory.ALREADY_RENTED, ADDRESS_HASH, firstAt);
		ListingReport second = report(listing.id(), ListingReportCategory.ALREADY_RENTED, ADDRESS_HASH, now());
		assertTrue(tx(() -> reports.addUnlessRepeated(first, firstAt.minus(WINDOW))));

		boolean stored = tx(() -> reports.addUnlessRepeated(second, firstAt.minusSeconds(1)));

		assertAll(
				() -> assertFalse(stored),
				() -> assertEquals(List.of(first.id()), reportIds(listing.id())));
	}

	/** E07S2-D6: a report of the same key older than the window does not absorb the new one. */
	@Test
	void addUnlessRepeated_sameKeyBeforeWindow_stored() {
		Fixture listing = insertListingRow("PUBLISHED");
		Instant firstAt = now().minusSeconds(60);
		ListingReport first = report(listing.id(), ListingReportCategory.ALREADY_RENTED, ADDRESS_HASH, firstAt);
		ListingReport second = report(listing.id(), ListingReportCategory.ALREADY_RENTED, ADDRESS_HASH, now());
		assertTrue(tx(() -> reports.addUnlessRepeated(first, firstAt.minus(WINDOW))));

		boolean stored = tx(() -> reports.addUnlessRepeated(second, firstAt.plusSeconds(1)));

		assertAll(
				() -> assertTrue(stored),
				() -> assertEquals(2, reportIds(listing.id()).size()));
	}

	/** E07S2-D6: the key is the listing, the category and the address hash; another category or address is stored. */
	@Test
	void addUnlessRepeated_otherCategoryOrAddress_stored() {
		Fixture listing = insertListingRow("PUBLISHED");
		Instant firstAt = now().minusSeconds(60);
		Instant since = firstAt.minusSeconds(1);
		ListingReport first = report(listing.id(), ListingReportCategory.WRONG_INFORMATION, ADDRESS_HASH, firstAt);
		ListingReport otherCategory = report(listing.id(), ListingReportCategory.ALREADY_RENTED, ADDRESS_HASH, now());
		ListingReport otherAddress = report(listing.id(), ListingReportCategory.WRONG_INFORMATION, OTHER_ADDRESS_HASH,
				now());
		assertTrue(tx(() -> reports.addUnlessRepeated(first, firstAt.minus(WINDOW))));

		boolean categoryStored = tx(() -> reports.addUnlessRepeated(otherCategory, since));
		boolean addressStored = tx(() -> reports.addUnlessRepeated(otherAddress, since));

		assertAll(
				() -> assertTrue(categoryStored),
				() -> assertTrue(addressStored),
				() -> assertEquals(3, reportIds(listing.id()).size()));
	}

	/** Without a transaction the advisory lock would be released at once and guard nothing: refused, nothing written. */
	@Test
	void addUnlessRepeated_noTransaction_refused() {
		Fixture listing = insertListingRow("PUBLISHED");
		Instant at = now();
		ListingReport report = report(listing.id(), ListingReportCategory.WRONG_INFORMATION, ADDRESS_HASH, at);

		assertThrows(IllegalStateException.class, () -> reports.addUnlessRepeated(report, at.minus(WINDOW)));
		assertEquals(List.of(), reportIds(listing.id()));
	}

	private ListingReport report(String listingId, ListingReportCategory category, String addressHash, Instant at) {
		ListingReportContent content = ListingReportContent.of(category, null, null, null, null, at);
		return ListingReport.create(ids.generateId(), listingId, null, content, addressHash, null, at);
	}

	private List<String> reportIds(String listingId) {
		return jdbc.queryForList("SELECT id FROM listing_reports WHERE listing_id = ? ORDER BY created_at", String.class,
				listingId);
	}

	/** A Live revision with every column a publication needs, one fee, gone live a minute ago. */
	private void insertLive(String listingId, int number) {
		Timestamp at = Timestamp.from(now().minusSeconds(60));
		String revisionId = ids.generateId();
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at,"
				+ " updated_at, title, description, terms_source, terms_captured_at, terms_monthly_rent,"
				+ " terms_deposit_basis, terms_deposit_months, terms_minimum_term_months, terms_payment_period_months,"
				+ " unit_asset_type, unit_province_code, unit_province_name, unit_ward_code, unit_ward_name, unit_bedrooms,"
				+ " unit_bathrooms, unit_area_sqm, submitted_at, submitted_by, fee_names_checked, went_live_at) VALUES (?,"
				+ " ?, ?, 'LIVE', ?, ?, ?, ?, ?, 'IN_EFFECT', ?, 8000000, 'MONTHS', 2, 6, 1, 'APARTMENT', '48', 'Đà Nẵng',"
				+ " '20194', 'Phường Hải Châu', 2, 1, 32.5, ?, ?, true, ?)", revisionId, listingId, number,
				ids.generateId(), at, at, TITLE, "Mô tả ".repeat(30), at, at, ids.generateId(), at);
		jdbc.update("INSERT INTO listing_revision_fees (revision_id, fee_no, name, basis, amount, charge_unit)"
				+ " VALUES (?, 1, 'Điện', 'AMOUNT', 3500, 'PER_KWH')", revisionId);
	}

	/** A Draft revision with the header columns only. */
	private void insertDraft(String listingId, int number) {
		Timestamp at = Timestamp.from(now());
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at,"
				+ " updated_at) VALUES (?, ?, ?, 'DRAFT', ?, ?, ?)", ids.generateId(), listingId, number, ids.generateId(),
				at, at);
	}

	/** A listings row written with SQL only, on its own agreement and unit, in the stored state given. */
	private Fixture insertListingRow(String state) {
		String id = ids.generateId();
		String code = ListingCode.draw(RANDOM).value();
		created.add(id);
		Timestamp at = Timestamp.from(now());
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
						+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, ?, ?, ?, ?)",
				id, code, ids.generateId(), ids.generateId(), state, ids.generateId(), at, at);
		return new Fixture(id, code);
	}

	private static Instant instant(Map<String, Object> row, String column) {
		return ((Timestamp) row.get(column)).toInstant();
	}

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	private record Fixture(String id, String code) {
	}
}
