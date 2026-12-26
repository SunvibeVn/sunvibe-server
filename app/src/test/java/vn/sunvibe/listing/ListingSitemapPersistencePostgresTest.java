package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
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
import vn.sunvibe.listing.core.domain.model.listing.DisplayConditions;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.PutLiveMoment;
import vn.sunvibe.listing.core.domain.model.listing.RevisionTerms;
import vn.sunvibe.listing.core.domain.model.listing.UnitAvailability;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.SitemapCandidate;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The candidates of the sitemap feed on a real PostgreSQL (listing-detail E07-S4 spec E07S4-D8, D7): the public list's
 * prefilter, by code, walked from a code without a gap or a repeat, each with its type, place, terms, fees and times.
 * The annotations are those of {@link ListingPublicListPersistencePostgresTest}, so this class shares its context. As
 * there, the rows of this class are confirmed on dates far after any other class's and the bound is one of them; rows are
 * seeded by SQL and the Sale's put live, times from the JVM clock (testing.md). Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingSitemapPersistencePostgresTest {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final LocalDate BOUND = LocalDate.of(2999, 6, 10);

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
			jdbc.update("DELETE FROM listing_history WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listings WHERE id = ?", id);
		}
		created.clear();
	}

	/** Stopped, archived, not validly confirmed, too old and never published listings are no candidates. */
	@Test
	void findSitemapCandidates_prefilter_publishedWithAHoldingConfirmation() {
		String onTheBound = shown(drawn(), BOUND);
		String later = shown(drawn(), BOUND.plusDays(3));
		for (String state : List.of("PAUSED", "URGENTLY_UNPUBLISHED", "ARCHIVED", "UNPUBLISHED")) {
			jdbc.update("UPDATE listings SET state = ? WHERE id = ?", state, shown(drawn(), BOUND));
		}
		jdbc.update("UPDATE listings SET freshness_latest_valid = false WHERE id = ?", shown(drawn(), BOUND));
		shown(drawn(), BOUND.minusDays(1));
		jdbc.update("DELETE FROM listing_publications WHERE listing_id = ?", shown(drawn(), BOUND));

		List<SitemapCandidate> candidates = read(null, 50);

		assertEquals(List.of(onTheBound, later).stream().map(this::code).sorted().toList(), codes(candidates));
	}

	/** Two at a time from the last code of each chunk: every row once, by code, digits before letters. */
	@Test
	void findSitemapCandidates_chunksOfTwo_codeOrderNoGapNoRepeat() {
		List<String> inOrder = List.of("TD-2222-2222", "TD-2222-222A", "TD-2222-A222", "TD-222Z-2222", "TD-9ZZZ-ZZZZ",
				"TD-A222-2222", "TD-Z999-9999");
		for (int index : List.of(4, 0, 6, 2, 5, 1, 3)) {
			// a later code is confirmed earlier, so the list's own order is another one
			shown(inOrder.get(index), BOUND.plusDays(10 - index));
		}

		List<String> walked = new ArrayList<>();
		String after = null;
		int calls = 0;
		while (true) {
			List<SitemapCandidate> chunk = read(after, 2);
			calls++;
			assertTrue(chunk.size() <= 2, "a chunk holds at most its limit");
			walked.addAll(codes(chunk));
			if (chunk.size() < 2) {
				break;
			}
			after = chunk.getLast().code();
		}

		int reads = calls;
		assertAll(
				() -> assertEquals(inOrder, codes(read(null, 50))),
				() -> assertEquals(inOrder, walked),
				() -> assertEquals(4, reads),
				() -> assertEquals(inOrder.subList(2, 7), codes(read("TD-2222-333A", 50)),
						"after a code no listing has"));
	}

	/** Each candidate carries its row, published terms with the fees in order, type, rooms, place and both times. */
	@Test
	void findSitemapCandidates_row_placeTypeTermsFeesAndTimes() {
		String withFees = shown("TD-3333-2222", BOUND, "Điện", "Internet");
		String withoutPlaceOrTime = shown("TD-3333-3333", BOUND.plusDays(1));
		jdbc.update("UPDATE listing_publications SET province_code = NULL, ward_code = NULL, property_type = NULL,"
				+ " bedrooms = 0, public_changed_at = NULL WHERE listing_id = ?", withoutPlaceOrTime);
		Instant changedAt = wentLiveAt(withFees).plusSeconds(90);
		jdbc.update("UPDATE listing_publications SET public_changed_at = ? WHERE listing_id = ?",
				Timestamp.from(changedAt), withFees);

		List<SitemapCandidate> candidates = read(null, 50);

		assertAll(
				() -> assertEquals(List.of(
						expected(withFees, BOUND, "APARTMENT", 2, "48", "20194", changedAt),
						expected(withoutPlaceOrTime, BOUND.plusDays(1), null, 0, null, null, null)), candidates),
				() -> assertEquals(List.of("Điện", "Internet"), candidates.getFirst().publishedTerms().fees().stream()
						.map(RevisionTerms.Fee::name).toList()),
				() -> assertEquals(List.of(changedAt, wentLiveAt(withoutPlaceOrTime)),
						candidates.stream().map(SitemapCandidate::lastChangedAt).toList()));
	}

	@Test
	void findSitemapCandidates_none_empty() {
		shown(drawn(), BOUND.minusDays(1));

		assertAll(
				() -> assertEquals(List.of(), read(null, 50)),
				() -> assertEquals(List.of(), read("TD-2222-2222", 50)));
	}

	private List<SitemapCandidate> read(String afterOrNull, int limit) {
		return tx(() -> listings.findSitemapCandidates(BOUND, afterOrNull, limit));
	}

	/** The candidate the existing reads describe: the row as findRow reads it, the terms as findPublication does. */
	private SitemapCandidate expected(String listingId, LocalDate confirmedOn, String propertyType, int bedrooms,
			String province, String ward, Instant publicChangedAt) {
		return tx(() -> new SitemapCandidate(listings.findRow(listingId).orElseThrow(),
				listings.findPublication(code(listingId)).orElseThrow().terms(), new FreshnessSummary(confirmedOn, true),
				code(listingId), propertyType, bedrooms, province, ward, wentLiveAt(listingId), publicChangedAt));
	}

	private static List<String> codes(List<SitemapCandidate> candidates) {
		return candidates.stream().map(SitemapCandidate::code).toList();
	}

	private static String drawn() {
		return ListingCode.draw(RANDOM).value();
	}

	/**
	 * A listing of that code put live by the Sale's command with these fees, so it has a publication row, then stored
	 * Published with a valid confirmation of that date as its latest record.
	 */
	private String shown(String code, LocalDate confirmedOn, String... feeNames) {
		String listingId = ids.generateId();
		created.add(listingId);
		Instant liveAt = now();
		Timestamp at = Timestamp.from(liveAt);
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
						+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, 'UNPUBLISHED', ?, ?, ?)",
				listingId, code, ids.generateId(), ids.generateId(), ids.generateId(), at, at);
		insertApproved(listingId, at, feeNames);
		tx(() -> {
			Listing listing = listings.findForPutLive(listingId, 1).orElseThrow();
			DisplayConditions holding = new DisplayConditions(ListingState.UNPUBLISHED, false, true, List.of(),
					listing.revision(1).orElseThrow().termsOrNull(), UnitAvailability.AVAILABLE, false,
					new FreshnessSummary(FreshnessPolicy.today(liveAt), true));
			assertEquals(List.of(), listing.tryPutLive(1, holding, PutLiveMoment.SALE_COMMAND, ids.generateId(), liveAt,
					ids.generateId(), ids.generateId()));
			listings.update(listing);
			return null;
		});
		jdbc.update("UPDATE listings SET state = 'PUBLISHED', freshness_confirmed_on = ?, freshness_latest_valid = true"
				+ " WHERE id = ?", Date.valueOf(confirmedOn), listingId);
		return listingId;
	}

	/** Revision 1, Approved, with every column a put live needs; its fees are INCLUDED ones. */
	private void insertApproved(String listingId, Timestamp at, String... feeNames) {
		String revisionId = ids.generateId();
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at,"
				+ " updated_at, title, description, terms_source, terms_captured_at, terms_monthly_rent,"
				+ " terms_deposit_basis, terms_deposit_months, terms_minimum_term_months, terms_payment_period_months,"
				+ " unit_asset_type, unit_province_code, unit_province_name, unit_ward_code, unit_ward_name, unit_bedrooms,"
				+ " unit_bathrooms, unit_area_sqm, submitted_at, submitted_by, fee_names_checked) VALUES (?, ?, 1,"
				+ " 'APPROVED', ?, ?, ?, 'Phòng trọ mới', ?, 'IN_EFFECT', ?, 8000000, 'MONTHS', 2, 6, 1, 'APARTMENT',"
				+ " '48', 'Đà Nẵng', '20194', 'Phường Hải Châu', 2, 1, 32.5, ?, ?, true)", revisionId, listingId,
				ids.generateId(), at, at, "Mô tả ".repeat(30), at, at, ids.generateId());
		for (int index = 0; index < feeNames.length; index++) {
			jdbc.update("INSERT INTO listing_revision_fees (revision_id, fee_no, name, basis, amount, charge_unit)"
					+ " VALUES (?, ?, ?, 'INCLUDED', NULL, NULL)", revisionId, index + 1, feeNames[index]);
		}
	}

	private Instant wentLiveAt(String listingId) {
		return jdbc.queryForObject("SELECT went_live_at FROM listing_publications WHERE listing_id = ?", Timestamp.class,
				listingId).toInstant();
	}

	private String code(String listingId) {
		return jdbc.queryForObject("SELECT code FROM listings WHERE id = ?", String.class, listingId);
	}

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}
}
