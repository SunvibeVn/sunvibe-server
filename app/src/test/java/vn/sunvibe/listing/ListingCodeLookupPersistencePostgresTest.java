package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingListCandidate;
import vn.sunvibe.listing.core.domain.repository.ListingListCriteria;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The code lookup's read of one list candidate by its code on a real PostgreSQL (listing-detail E07-S15b spec section
 * 4.2, E07S15b-D7, ST-5): the list's own statement with one equality on the code, answering the same candidate the list
 * answers for that listing, live terms with their fees and the publication flag included; empty for an unknown code and
 * for the code in another case. The annotations are those of {@link ListingListPersistencePostgresTest}, so this class
 * shares its context; its rows are seeded by SQL, times from the JVM clock. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingCodeLookupPersistencePostgresTest {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final String TITLE = "Phòng trọ mới gần chợ Hải Châu";
	/** Larger than the rows of any context sharing this database. */
	private static final int ALL = 1_000;
	private static final String UNKNOWN_CODE = "TD-ZZZZ-ZZZZ";

	@Autowired
	private ListingDomainRepository listings;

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
			jdbc.update("DELETE FROM listing_publications WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listings WHERE id = ?", id);
		}
		created.clear();
	}

	/** E07S15b-D7: the candidate of that code equals the list's candidate of the same listing. */
	@Test
	void findListCandidateByCode_liveWithFees_equalsListCandidate() {
		String code = ListingCode.draw(RANDOM).value();
		String listingId = insertListingRow(code, "PUBLISHED");
		String liveRevision = insertRevision(listingId, 1, "LIVE");
		insertFee(liveRevision, 2, "Nước", "INCLUDED", null, null);
		insertFee(liveRevision, 1, "Điện", "AMOUNT", 3500L, "PER_KWH");
		insertPublication(listingId);

		ListingListCandidate listed = tx(() -> listings.findListCandidates(ListingListCriteria.NONE, null, ALL))
				.stream().filter(candidate -> candidate.row().listingId().equals(listingId)).findFirst().orElseThrow();
		Optional<ListingListCandidate> found = tx(() -> listings.findListCandidateByCode(code));

		assertAll(
				() -> assertEquals(Optional.of(listed), found),
				() -> assertTrue(found.orElseThrow().published()),
				() -> assertEquals(2, found.orElseThrow().liveTermsOrNull().fees().size()));
	}

	/** E07S15b-D7: a code no listing holds gives no candidate. */
	@Test
	void findListCandidateByCode_unknownCode_empty() {
		insertListingRow(ListingCode.draw(RANDOM).value(), "UNPUBLISHED");

		assertEquals(Optional.empty(), tx(() -> listings.findListCandidateByCode(UNKNOWN_CODE)));
	}

	/** E07S15b-D7: the equality is exact; the normalizer upper-cases before the read. */
	@Test
	void findListCandidateByCode_lowerCaseCode_empty() {
		String code = ListingCode.draw(RANDOM).value();
		insertListingRow(code, "UNPUBLISHED");

		assertAll(
				() -> assertTrue(tx(() -> listings.findListCandidateByCode(code)).isPresent()),
				() -> assertEquals(Optional.empty(),
						tx(() -> listings.findListCandidateByCode(code.toLowerCase(Locale.ROOT)))));
	}

	/** A publication row of the listing with every column it needs, copied from the listing's own row. */
	private void insertPublication(String listingId) {
		jdbc.update("INSERT INTO listing_publications (listing_id, code, transaction_type, bedrooms, bathrooms,"
				+ " area_sqm, monthly_rent, deposit_basis, deposit_months, minimum_term_months, payment_period_months,"
				+ " title, description, feature_air_conditioner, feature_water_heater, feature_fridge, feature_balcony,"
				+ " feature_elevator, feature_motorbike_parking, feature_car_parking, feature_internet,"
				+ " feature_no_shared_landlord, went_live_at, unit_id, agreement_id, terms_digest, row_version)"
				+ " SELECT id, code, transaction_type, 2, 1, 32.5, 8000000, 'MONTHS', 2, 6, 1, ?, ?, false, false,"
				+ " false, false, false, false, false, false, false, ?, unit_id, agreement_id, ?, 0 FROM listings"
				+ " WHERE id = ?", TITLE, "Mô tả ".repeat(30), Timestamp.from(now()), "a".repeat(64), listingId);
	}

	private void insertFee(String revisionId, int feeNo, String name, String basis, Long amountOrNull,
			String chargeUnitOrNull) {
		jdbc.update("INSERT INTO listing_revision_fees (revision_id, fee_no, name, basis, amount, charge_unit)"
				+ " VALUES (?, ?, ?, ?, ?, ?)", revisionId, feeNo, name, basis, amountOrNull, chargeUnitOrNull);
	}

	/** A revision with every column a submitted revision needs; went live a minute ago when Live. Returns its id. */
	private String insertRevision(String listingId, int number, String status) {
		String id = ids.generateId();
		Timestamp at = Timestamp.from(now().minusSeconds(60));
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at,"
				+ " updated_at, title, description, terms_source, terms_captured_at, terms_monthly_rent,"
				+ " terms_deposit_basis, terms_deposit_months, terms_minimum_term_months, terms_payment_period_months,"
				+ " unit_asset_type, unit_province_code, unit_province_name, unit_ward_code, unit_ward_name, unit_bedrooms,"
				+ " unit_bathrooms, unit_area_sqm, submitted_at, submitted_by, fee_names_checked, went_live_at) VALUES (?,"
				+ " ?, ?, ?, ?, ?, ?, ?, ?, 'IN_EFFECT', ?, 8000000, 'MONTHS', 2, 6, 1, 'APARTMENT', '48', 'Đà Nẵng',"
				+ " '20194', 'Phường Hải Châu', 2, 1, 32.5, ?, ?, true, ?)", id, listingId, number, status,
				ids.generateId(), at, at, TITLE, "Mô tả ".repeat(30), at, at, ids.generateId(),
				"LIVE".equals(status) ? at : null);
		return id;
	}

	/** A listings row of that code written with SQL only, on its own unit and agreement. */
	private String insertListingRow(String code, String state) {
		String id = ids.generateId();
		created.add(id);
		Instant createdAt = now();
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
						+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, ?, ?, ?, ?)",
				id, code, ids.generateId(), ids.generateId(), state, ids.generateId(),
				Timestamp.from(createdAt), Timestamp.from(createdAt));
		return id;
	}

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}
}
