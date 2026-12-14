package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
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
import vn.sunvibe.listing.core.domain.model.listing.PublicFingerprint;
import vn.sunvibe.listing.core.domain.model.listing.PutLiveMoment;
import vn.sunvibe.listing.core.domain.model.listing.TermsSource;
import vn.sunvibe.listing.core.domain.model.listing.UnitAvailability;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.PublicationCandidate;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The statements of the listing job on a real PostgreSQL (listing-publish E06-S7c spec E06S7c-D2, D4, D6, D11; criteria
 * LJ-10, LJ-11; plan Review Focus 4 and 5): the guarded fingerprint write never overwrites a row it did not read, the
 * fingerprint goes with its listing, the lease is taken only when free or ended and released only by its own token, the
 * pages walk the publication rows in id order, the candidates hold each listing's own fees, and the delete keeps the
 * others. The annotations are those of {@link ListingPublicationPersistencePostgresTest}, so this class shares its
 * context; rows are seeded by SQL, times from the JVM clock (testing.md). Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingEvaluationPersistencePostgresTest {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final String TITLE = "Phòng trọ mới gần chợ Hải Châu";
	private static final String TOKEN_A = "token-a-0000";
	private static final String TOKEN_B = "token-b-0000";
	/** Sorts before every generated ULID, so rows other classes of the context leave never enter these pages. */
	private static final String PAGE_ID = "00E06S7C%018d";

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
		for (String id : List.copyOf(created)) {
			deleteListing(id);
		}
		created.clear();
		jdbc.update("DELETE FROM listing_evaluation_leases");
	}

	/** LJ-10: the write lands only on the row it read, or as an insert where none exists. */
	@Test
	void saveFingerprint_staleRead_notWritten() {
		String listingId = insertListingRow(ids.generateId(), "PUBLISHED");
		Instant first = now();
		Instant later = first.plusSeconds(5);

		boolean firstWrite = tx(() -> listings.saveFingerprint(listingId, null, new PublicFingerprint(true, 3), first));
		String afterFirst = fingerprintRow(listingId);
		boolean staleRead = tx(() -> listings.saveFingerprint(listingId, new PublicFingerprint(false, 3),
				new PublicFingerprint(false, 9), later));
		String afterStale = fingerprintRow(listingId);
		boolean noneReadRowExists = tx(() -> listings.saveFingerprint(listingId, null, new PublicFingerprint(false, 9),
				later));
		String afterNoneRead = fingerprintRow(listingId);
		boolean freshRead = tx(() -> listings.saveFingerprint(listingId, new PublicFingerprint(true, 3),
				new PublicFingerprint(false, 4), later));
		String afterFresh = fingerprintRow(listingId);

		assertAll(
				() -> assertEquals(true, firstWrite, "none stored, read none: written"),
				() -> assertEquals("true 3 " + first, afterFirst),
				() -> assertEquals(false, staleRead, "a stale read is not written"),
				() -> assertEquals("true 3 " + first, afterStale),
				() -> assertEquals(false, noneReadRowExists, "read none while a row exists: not written"),
				() -> assertEquals("true 3 " + first, afterNoneRead),
				() -> assertEquals(true, freshRead, "the row read: written"),
				() -> assertEquals("false 4 " + later, afterFresh));
	}

	/**
	 * listing-detail E07-S3 spec E07S3-D10: the KT-1 date is inserted and read back as the stored fingerprint's third
	 * component; an update guarded on the date read is written; an update whose read date is stale (another writer stored a
	 * different one) changes no row, as the guard does for the row version above.
	 */
	@Test
	void saveFingerprint_visitedOn_roundTripAndGuard() {
		String listingId = liveListing(ids.generateId());
		LocalDate dateA = LocalDate.of(2026, 11, 20);
		LocalDate dateB = LocalDate.of(2026, 11, 25);
		LocalDate otherWriters = LocalDate.of(2026, 11, 27);
		Instant first = now();
		Instant later = first.plusSeconds(5);

		boolean inserted = tx(() -> listings.saveFingerprint(listingId, null, new PublicFingerprint(true, 3, dateA),
				first));
		PublicFingerprint readBack = tx(() -> listings.findPublicationCandidates(List.of(listingId))).getFirst()
				.storedOrNull();
		boolean updated = tx(() -> listings.saveFingerprint(listingId, new PublicFingerprint(true, 3, dateA),
				new PublicFingerprint(true, 3, dateB), later));
		String afterUpdate = fingerprintDateRow(listingId);
		jdbc.update("UPDATE listing_public_fingerprints SET visited_on = ? WHERE listing_id = ?",
				java.sql.Date.valueOf(otherWriters), listingId);
		boolean staleDate = tx(() -> listings.saveFingerprint(listingId, new PublicFingerprint(true, 3, dateB),
				new PublicFingerprint(false, 3), later.plusSeconds(5)));
		String afterStale = fingerprintDateRow(listingId);

		assertAll(
				() -> assertEquals(true, inserted, "none stored, read none: written"),
				() -> assertEquals(new PublicFingerprint(true, 3, dateA), readBack),
				() -> assertEquals(true, updated, "the row and its date read: written"),
				() -> assertEquals("true 3 " + dateB + " " + later, afterUpdate),
				() -> assertEquals(false, staleDate, "a stale date read is not written"),
				() -> assertEquals("true 3 " + otherWriters + " " + later, afterStale));
	}

	/** LJ-10: a listing's fingerprint goes with the listing. */
	@Test
	void listingDeleted_fingerprintRow_cascade() {
		String listingId = liveListing(ids.generateId(), "Điện");
		tx(() -> listings.saveFingerprint(listingId, null, new PublicFingerprint(true, rowVersion(listingId)), now()));
		boolean before = fingerprintRow(listingId) != null;

		deleteListing(listingId);

		assertEquals(List.of(true, false), List.of(before, fingerprintRow(listingId) != null));
	}

	/** LJ-11: a lease held is not taken; an ended one is; only its own token releases it. */
	@Test
	void claimEvaluationLease_heldThenFree() {
		Instant now = now();
		Instant heldUntil = now.plus(Duration.ofMinutes(1));
		upsertLease(TOKEN_B, heldUntil);

		boolean whileHeld = tx(() -> listings.claimEvaluationLease(TOKEN_A, now, now.plus(Duration.ofMinutes(1))));
		String afterHeld = leaseRow();
		Instant later = heldUntil.plusSeconds(1);
		boolean afterEnd = tx(() -> listings.claimEvaluationLease(TOKEN_A, later, later.plus(Duration.ofMinutes(1))));
		String afterTaken = leaseRow();
		tx(() -> {
			listings.releaseEvaluationLease(TOKEN_B, later.plusSeconds(1));
			return null;
		});
		String afterOthersRelease = leaseRow();
		Instant releasedAt = later.plusSeconds(2);
		tx(() -> {
			listings.releaseEvaluationLease(TOKEN_A, releasedAt);
			return null;
		});
		String afterOwnRelease = leaseRow();

		assertAll(
				() -> assertEquals(false, whileHeld, "a claim while another holds the lease"),
				() -> assertEquals(TOKEN_B + " " + heldUntil, afterHeld),
				() -> assertEquals(true, afterEnd, "a claim after the lease ended"),
				() -> assertEquals(TOKEN_A + " " + later.plus(Duration.ofMinutes(1)), afterTaken),
				() -> assertEquals(afterTaken, afterOthersRelease, "another token's release changes nothing"),
				() -> assertEquals(TOKEN_A + " " + releasedAt, afterOwnRelease));
	}

	/** Review Focus 4: a lease whose end is exactly the claim's time is taken (the end has passed or is now). */
	@Test
	void claimEvaluationLease_endEqualsNow_taken() {
		Instant now = now();
		upsertLease(TOKEN_B, now);

		boolean taken = tx(() -> listings.claimEvaluationLease(TOKEN_A, now, now.plus(Duration.ofMinutes(1))));

		assertAll(
				() -> assertEquals(true, taken),
				() -> assertEquals(TOKEN_A + " " + now.plus(Duration.ofMinutes(1)), leaseRow()));
	}

	/** The pages walk the publication rows in id order after the cursor; a listing without a row is never paged. */
	@Test
	void findPublishedListingIdsAfter_idOrderAfterCursor() {
		String first = liveListing(String.format(PAGE_ID, 1), "Điện");
		String second = liveListing(String.format(PAGE_ID, 2), "Điện");
		insertListingRow(String.format(PAGE_ID, 3), "UNPUBLISHED");
		String third = liveListing(String.format(PAGE_ID, 4), "Điện");

		List<String> firstPage = tx(() -> listings.findPublishedListingIdsAfter(null, 2));
		List<String> nextPage = tx(() -> listings.findPublishedListingIdsAfter(second, 1));

		assertEquals(List.of(List.of(first, second), List.of(third)), List.of(firstPage, nextPage));
	}

	/**
	 * Review Focus 5: the candidates of two listings, one with two fees and one with none, and an id without a
	 * publication row: each holds its own row, its published terms with its own fees in fee order (taken at the put-live
	 * time), its freshness summary and its stored fingerprint or none, in id order.
	 */
	@Test
	void findPublicationCandidates_feesOfEachListing_inFeeOrder() {
		String withFees = liveListing(ids.generateId(), "Điện", "Internet");
		String withoutFees = liveListing(ids.generateId());
		String withoutRow = insertListingRow(ids.generateId(), "UNPUBLISHED");
		LocalDate confirmedOn = FreshnessPolicy.today(now()).minusDays(2);
		jdbc.update("UPDATE listings SET freshness_confirmed_on = ?, freshness_latest_valid = false WHERE id = ?",
				java.sql.Date.valueOf(confirmedOn), withFees);
		jdbc.update("INSERT INTO listing_public_fingerprints (listing_id, visible, listing_row_version, evaluated_at)"
				+ " VALUES (?, false, 7, ?)", withFees, Timestamp.from(now()));
		List<PublicationCandidate> expected = new ArrayList<>(List.of(
				expectedCandidate(withFees, new FreshnessSummary(confirmedOn, false), new PublicFingerprint(false, 7)),
				expectedCandidate(withoutFees, FreshnessSummary.none(), null)));
		expected.sort(Comparator.comparing(candidate -> candidate.row().listingId()));

		List<PublicationCandidate> candidates = tx(() -> listings.findPublicationCandidates(
				List.of(withoutRow, withoutFees, withFees)));

		assertAll(
				() -> assertEquals(expected, candidates),
				() -> assertEquals(List.of(List.of("Điện", "Internet"), List.of()), feeNames(candidates,
						withFees, withoutFees)),
				() -> assertEquals(List.of(TermsSource.IN_EFFECT, TermsSource.IN_EFFECT), candidates.stream()
						.map(candidate -> candidate.publishedTerms().source()).toList()),
				() -> assertEquals(candidates.stream().map(candidate -> wentLiveAt(candidate.row().listingId())).toList(),
						candidates.stream().map(candidate -> candidate.publishedTerms().capturedAt()).toList()),
				() -> assertEquals(candidates.stream().map(candidate -> rowVersion(candidate.row().listingId())).toList(),
						candidates.stream().map(candidate -> candidate.row().rowVersion()).toList()),
				() -> assertEquals(2, candidates.size(), "the id without a publication row is left out"));
	}

	/** The delete removes the fingerprints of the ids given and keeps the others. */
	@Test
	void deleteFingerprints_ofTheIds_othersKept() {
		String first = insertListingRow(ids.generateId(), "PUBLISHED");
		String second = insertListingRow(ids.generateId(), "PUBLISHED");
		String third = insertListingRow(ids.generateId(), "PUBLISHED");
		for (String listingId : List.of(first, second, third)) {
			jdbc.update("INSERT INTO listing_public_fingerprints (listing_id, visible, listing_row_version, evaluated_at)"
					+ " VALUES (?, true, 0, ?)", listingId, Timestamp.from(now()));
		}

		tx(() -> {
			listings.deleteFingerprints(List.of(first, second));
			return null;
		});

		assertEquals(List.of(third), jdbc.queryForList("SELECT listing_id FROM listing_public_fingerprints"
				+ " WHERE listing_id IN (?, ?, ?) ORDER BY listing_id", String.class, first, second, third));
	}

	/** The candidate the existing reads describe: the row as findRow reads it, the terms as findPublication reads them. */
	private PublicationCandidate expectedCandidate(String listingId, FreshnessSummary freshness,
			PublicFingerprint storedOrNull) {
		return tx(() -> new PublicationCandidate(listings.findRow(listingId).orElseThrow(),
				listings.findPublication(code(listingId)).orElseThrow().terms(), freshness, storedOrNull));
	}

	private static List<List<String>> feeNames(List<PublicationCandidate> candidates, String... listingIds) {
		List<List<String>> names = new ArrayList<>();
		for (String listingId : listingIds) {
			names.add(candidates.stream().filter(candidate -> candidate.row().listingId().equals(listingId))
					.flatMap(candidate -> candidate.publishedTerms().fees().stream()).map(fee -> fee.name()).toList());
		}
		return names;
	}

	/** A listing with its revision 1 put live by the Sale's command, so it has a publication row with these fees. */
	private String liveListing(String listingId, String... feeNames) {
		insertListingRow(listingId, "UNPUBLISHED");
		insertFull(listingId, 1, feeNames);
		Instant now = now();
		tx(() -> {
			Listing listing = listings.findForPutLive(listingId, 1).orElseThrow();
			assertEquals(List.of(), listing.tryPutLive(1, holding(listing, now), PutLiveMoment.SALE_COMMAND,
					ids.generateId(), now, ids.generateId(), ids.generateId()));
			listings.update(listing);
			return null;
		});
		return listingId;
	}

	/** Every display condition holding for revision 1: its own terms in effect, available, confirmed today. */
	private static DisplayConditions holding(Listing listing, Instant now) {
		return new DisplayConditions(ListingState.UNPUBLISHED, false, true, List.of(),
				listing.revision(1).orElseThrow().termsOrNull(), UnitAvailability.AVAILABLE, false,
				new FreshnessSummary(FreshnessPolicy.today(now), true));
	}

	/** An Approved revision with every column a put live needs; the first fee AMOUNT, the others INCLUDED. */
	private void insertFull(String listingId, int number, String... feeNames) {
		Timestamp at = Timestamp.from(now());
		String revisionId = ids.generateId();
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at,"
				+ " updated_at, title, description, terms_source, terms_captured_at, terms_monthly_rent,"
				+ " terms_deposit_basis, terms_deposit_months, terms_minimum_term_months, terms_payment_period_months,"
				+ " unit_asset_type, unit_province_code, unit_province_name, unit_ward_code, unit_ward_name, unit_bedrooms,"
				+ " unit_bathrooms, unit_area_sqm, submitted_at, submitted_by, fee_names_checked) VALUES (?, ?, ?,"
				+ " 'APPROVED', ?, ?, ?, ?, ?, 'IN_EFFECT', ?, 8000000, 'MONTHS', 2, 6, 1, 'APARTMENT', '48', 'Đà Nẵng',"
				+ " '20194', 'Phường Hải Châu', 2, 1, 32.5, ?, ?, true)", revisionId, listingId, number, ids.generateId(),
				at, at, TITLE, "Mô tả ".repeat(30), at, at, ids.generateId());
		for (int index = 0; index < feeNames.length; index++) {
			if (index == 0) {
				jdbc.update("INSERT INTO listing_revision_fees (revision_id, fee_no, name, basis, amount, charge_unit)"
						+ " VALUES (?, 1, ?, 'AMOUNT', 3500, 'PER_KWH')", revisionId, feeNames[index]);
			} else {
				jdbc.update("INSERT INTO listing_revision_fees (revision_id, fee_no, name, basis, amount, charge_unit)"
						+ " VALUES (?, ?, ?, 'INCLUDED', NULL, NULL)", revisionId, index + 1, feeNames[index]);
			}
		}
	}

	/** A listings row written with SQL only, with the id given, on its own agreement and unit, in the state given. */
	private String insertListingRow(String id, String state) {
		created.add(id);
		Timestamp at = Timestamp.from(now());
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
						+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, ?, ?, ?, ?)",
				id, ListingCode.draw(RANDOM).value(), ids.generateId(), ids.generateId(), state, ids.generateId(), at, at);
		return id;
	}

	/** The listing and every row of it; its publication, fee and fingerprint rows go by the cascades. */
	private void deleteListing(String id) {
		jdbc.update("DELETE FROM listing_freshness_records WHERE listing_id = ?", id);
		jdbc.update("DELETE FROM listing_revision_fees WHERE revision_id IN"
				+ " (SELECT id FROM listing_revisions WHERE listing_id = ?)", id);
		jdbc.update("DELETE FROM listing_history WHERE listing_id = ?", id);
		jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", id);
		jdbc.update("DELETE FROM listings WHERE id = ?", id);
		created.remove(id);
	}

	/** The lease row of another run, written as an upsert so a row left before this test never collides. */
	private void upsertLease(String token, Instant until) {
		jdbc.update("INSERT INTO listing_evaluation_leases (name, lease_token, lease_until) VALUES ('LISTING_EVALUATION',"
				+ " ?, ?) ON CONFLICT (name) DO UPDATE SET lease_token = EXCLUDED.lease_token, lease_until ="
				+ " EXCLUDED.lease_until", token, Timestamp.from(until));
	}

	/** The fingerprint row as "visible version evaluatedAt", or null when none is stored. */
	private String fingerprintRow(String listingId) {
		return jdbc.query("SELECT visible, listing_row_version, evaluated_at FROM listing_public_fingerprints"
				+ " WHERE listing_id = ?", (rs, n) -> rs.getBoolean(1) + " " + rs.getLong(2) + " "
				+ rs.getTimestamp(3).toInstant(), listingId).stream().findFirst().orElse(null);
	}

	/** The fingerprint row as "visible version visitedOn evaluatedAt", or null when none is stored. */
	private String fingerprintDateRow(String listingId) {
		return jdbc.query("SELECT visible, listing_row_version, visited_on, evaluated_at FROM listing_public_fingerprints"
				+ " WHERE listing_id = ?", (rs, n) -> rs.getBoolean(1) + " " + rs.getLong(2) + " "
				+ (rs.getDate(3) == null ? null : rs.getDate(3).toLocalDate()) + " " + rs.getTimestamp(4).toInstant(),
				listingId).stream().findFirst().orElse(null);
	}

	/** The lease row as "token until", or null when none is stored. */
	private String leaseRow() {
		return jdbc.query("SELECT lease_token, lease_until FROM listing_evaluation_leases WHERE name ="
				+ " 'LISTING_EVALUATION'", (rs, n) -> rs.getString(1) + " " + rs.getTimestamp(2).toInstant())
				.stream().findFirst().orElse(null);
	}

	private Instant wentLiveAt(String listingId) {
		return jdbc.queryForObject("SELECT went_live_at FROM listing_publications WHERE listing_id = ?", Timestamp.class,
				listingId).toInstant();
	}

	private String code(String listingId) {
		return jdbc.queryForObject("SELECT code FROM listings WHERE id = ?", String.class, listingId);
	}

	private long rowVersion(String listingId) {
		return jdbc.queryForObject("SELECT row_version FROM listings WHERE id = ?", Long.class, listingId);
	}

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}
}
