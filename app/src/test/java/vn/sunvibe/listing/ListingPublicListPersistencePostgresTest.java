package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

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
import vn.sunvibe.listing.core.domain.model.listing.ListingPublication;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.PublicListOrder;
import vn.sunvibe.listing.core.domain.model.listing.PutLiveMoment;
import vn.sunvibe.listing.core.domain.model.listing.UnitAvailability;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.PublicListCandidate;
import vn.sunvibe.listing.core.domain.repository.PublicListCriteria;
import vn.sunvibe.listing.core.domain.repository.PublicListCursor;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The reads of the public list on a real PostgreSQL (listing-search E07-S13 spec E07S13-D8, D10): the candidates come
 * newest confirmation first, then the latest put live, then the code, walked by keyset without a gap or a repeat; the
 * SQL prefilter keeps only listings with a publication row, stored Published, whose latest record is a valid
 * confirmation on or after the bound; the page's publications are read by their codes. The annotations are those of
 * {@link ListingEvaluationPersistencePostgresTest}, so this class shares its context. The rows of this class are confirmed
 * on dates far after any other class's, and the bound is one of them, so rows other classes leave never pass it; rows are
 * seeded by SQL and the Sale's put live, times from the JVM clock (testing.md). Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingPublicListPersistencePostgresTest {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final String TITLE = "Phòng trọ mới gần chợ Hải Châu";
	/** The bound of every read here: far after the confirmations other classes of the context write. */
	private static final LocalDate BOUND = LocalDate.of(2999, 1, 10);
	private static final Comparator<PublicListCandidate> LIST_ORDER = Comparator
			.comparing((PublicListCandidate candidate) -> candidate.freshness().confirmedOnOrNull()).reversed()
			.thenComparing(Comparator.comparing(PublicListCandidate::wentLiveAt).reversed())
			.thenComparing(PublicListCandidate::code);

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
	}

	/**
	 * E07S13-D8: a later confirmation date first; within a date the later put live first; within one date and one live
	 * time the code ascending.
	 */
	@Test
	void findPublicListCandidates_order_confirmedDescLiveDescCodeAsc() {
		Instant early = now().plusSeconds(10);
		Instant late = early.plusSeconds(60);
		String laterDate = shown(BOUND.plusDays(2), early);
		String laterLive = shown(BOUND.plusDays(1), late);
		String tieFirst = shown(BOUND.plusDays(1), early);
		String tieSecond = shown(BOUND.plusDays(1), early);
		List<String> tie = List.of(code(tieFirst), code(tieSecond)).stream().sorted().toList();

		List<PublicListCandidate> candidates = tx(() -> listings.findPublicListCandidates(BOUND,
				PublicListCriteria.NONE, null, 10));

		assertEquals(List.of(code(laterDate), code(laterLive), tie.get(0), tie.get(1)), codes(candidates));
	}

	/** E07S13-D8: seven rows with ties, read two at a time from each page's last: every row once, in the list's order. */
	@Test
	void findPublicListCandidates_keysetAcrossCalls_noGapNoRepeat() {
		Instant early = now().plusSeconds(10);
		Instant late = early.plusSeconds(60);
		List<String> seeded = List.of(
				shown(BOUND.plusDays(3), early), shown(BOUND.plusDays(3), early), shown(BOUND.plusDays(3), late),
				shown(BOUND.plusDays(2), late), shown(BOUND.plusDays(2), late),
				shown(BOUND, early), shown(BOUND, late));
		List<PublicListCandidate> whole = tx(() -> listings.findPublicListCandidates(BOUND, PublicListCriteria.NONE,
				null, 100));

		List<String> walked = new ArrayList<>();
		PublicListCursor cursor = null;
		int calls = 0;
		while (true) {
			PublicListCursor after = cursor;
			List<PublicListCandidate> page = tx(() -> listings.findPublicListCandidates(BOUND, PublicListCriteria.NONE,
					after, 2));
			calls++;
			assertTrue(page.size() <= 2, "a page holds at most its limit");
			if (page.isEmpty()) {
				break;
			}
			walked.addAll(codes(page));
			cursor = PublicListCursor.after(page.getLast());
		}

		List<String> expected = whole.stream().sorted(LIST_ORDER).map(PublicListCandidate::code).toList();
		int reads = calls;
		assertAll(
				() -> assertEquals(seeded.stream().map(this::code).sorted().toList(),
						codes(whole).stream().sorted().toList(), "the seven rows, no other"),
				() -> assertEquals(expected, codes(whole), "the one read is in the list's order"),
				() -> assertEquals(expected, walked, "every row once, in order"),
				() -> assertEquals(5, reads, "four pages, then an empty one"));
	}

	/**
	 * E07S13-D8 prefilter: a Paused listing, one whose latest record is not a valid confirmation, one confirmed the day
	 * before the bound and one without a publication row are left out; the kept rows carry their row, their published
	 * terms with the fees in fee number order, their freshness summary, code and live time.
	 */
	@Test
	void findPublicListCandidates_prefilter_onlyPublishedLatestValidHolding() {
		Instant liveAt = now().plusSeconds(10);
		String withFees = shown(BOUND, liveAt, "Điện", "Internet");
		String withoutFees = shown(BOUND.plusDays(3), liveAt);
		String paused = shown(BOUND.plusDays(1), liveAt);
		jdbc.update("UPDATE listings SET state = 'PAUSED' WHERE id = ?", paused);
		String notValid = shown(BOUND.plusDays(1), liveAt);
		jdbc.update("UPDATE listings SET freshness_latest_valid = false WHERE id = ?", notValid);
		shown(BOUND.minusDays(1), liveAt);
		String withoutRow = insertListingRow(ids.generateId(), "PUBLISHED");
		jdbc.update("UPDATE listings SET freshness_confirmed_on = ?, freshness_latest_valid = true WHERE id = ?",
				java.sql.Date.valueOf(BOUND.plusDays(1)), withoutRow);

		List<PublicListCandidate> candidates = tx(() -> listings.findPublicListCandidates(BOUND,
				PublicListCriteria.NONE, null, 10));

		assertAll(
				() -> assertEquals(List.of(expectedCandidate(withoutFees, BOUND.plusDays(3)),
						expectedCandidate(withFees, BOUND)), candidates),
				() -> assertEquals(List.of("Điện", "Internet"), candidates.get(1).publishedTerms().fees().stream()
						.map(fee -> fee.name()).toList()),
				() -> assertEquals(List.of(wentLiveAt(withoutFees), wentLiveAt(withFees)), candidates.stream()
						.map(PublicListCandidate::wentLiveAt).toList()));
	}

	/**
	 * E07S13-D10: the publication rows of the codes given, each with its fee rows in fee number order; a code no row
	 * holds is left out, and no code answers nothing.
	 */
	@Test
	void findPublications_codes_rowsWithFeesUnknownLeftOut() {
		Instant liveAt = now().plusSeconds(10);
		String withFees = shown(BOUND, liveAt, "Điện", "Nước", "Internet");
		String withoutFees = shown(BOUND, liveAt);
		String unknown = ListingCode.draw(RANDOM).value();
		Map<String, ListingPublication> expected = tx(() -> List.of(withFees, withoutFees).stream()
				.map(listingId -> listings.findPublication(code(listingId)).orElseThrow())
				.collect(Collectors.toMap(ListingPublication::code, Function.identity())));

		List<ListingPublication> found = tx(() -> listings.findPublications(
				List.of(code(withFees), unknown, code(withoutFees))));

		assertAll(
				() -> assertEquals(2, found.size(), "the unknown code is left out"),
				() -> assertEquals(expected, found.stream().collect(Collectors.toMap(ListingPublication::code,
						Function.identity()))),
				() -> assertEquals(List.of("Điện", "Nước", "Internet"), found.stream()
						.filter(publication -> publication.listingId().equals(withFees))
						.flatMap(publication -> publication.terms().fees().stream()).map(fee -> fee.name()).toList()),
				() -> assertEquals(List.of(), tx(() -> listings.findPublications(List.of()))));
	}

	/**
	 * listing-search E07-S8 spec S8-AC-1 (BR-3): the province keeps its listings only, the wards those wards only, both
	 * with AND and the wards with OR; a ward of another province matches nothing under that province.
	 */
	@Test
	void findPublicListCandidates_placeFilter_provinceAndWards() {
		Instant liveAt = now().plusSeconds(10);
		String haiChau = placed(shown(BOUND, liveAt), "48", "20194", 8_000_000);
		String second = placed(shown(BOUND, liveAt), "48", "20242", 8_000_000);
		String third = placed(shown(BOUND, liveAt), "48", "20197", 8_000_000);
		placed(shown(BOUND, liveAt), "01", "00004", 8_000_000);

		assertAll(
				() -> assertEquals(sortedCodes(haiChau, second, third),
						sorted(read(new PublicListCriteria("48", List.of(), null, null,
								PublicListOrder.LATEST_CONFIRMED)))),
				() -> assertEquals(sortedCodes(haiChau, second), sorted(read(new PublicListCriteria("48",
						List.of("20194", "20242"), null, null, PublicListOrder.LATEST_CONFIRMED)))),
				() -> assertEquals(List.of(code(haiChau)), codes(read(new PublicListCriteria(null, List.of("20194"),
						null, null, PublicListOrder.LATEST_CONFIRMED)))),
				() -> assertEquals(List.of(), codes(read(new PublicListCriteria("01", List.of("20194"), null, null,
						PublicListOrder.LATEST_CONFIRMED)))));
	}

	/** S8-AC-2 (BR-2): a listing without a place is listed without a place filter and never matches one. */
	@Test
	void findPublicListCandidates_noPlace_onlyUnfiltered() {
		Instant liveAt = now().plusSeconds(10);
		String withPlace = placed(shown(BOUND, liveAt), "48", "20194", 8_000_000);
		String withoutPlace = placed(shown(BOUND, liveAt), null, null, 8_000_000);

		assertAll(
				() -> assertEquals(sortedCodes(withPlace, withoutPlace), sorted(read(PublicListCriteria.NONE))),
				() -> assertEquals(List.of(code(withPlace)), codes(read(new PublicListCriteria("48", List.of(), null,
						null, PublicListOrder.LATEST_CONFIRMED)))),
				() -> assertEquals(List.of(code(withPlace)), codes(read(new PublicListCriteria(null,
						List.of("20194"), null, null, PublicListOrder.LATEST_CONFIRMED)))));
	}

	/**
	 * S8-AC-3 (BR-4 order 2, US-5 AC-2): seven rows, four at one rent across chunk boundaries, read two at a time from each
	 * chunk's last: the same rows in the same order as one read, rent ascending, then the default order.
	 */
	@Test
	void findPublicListCandidates_rentAscKeyset_noGapNoRepeat() {
		List<String> seeded = sevenWithEqualRents();
		PublicListCriteria criteria = new PublicListCriteria(null, List.of(), null, null, PublicListOrder.RENT_ASC);
		List<PublicListCandidate> whole = tx(() -> listings.findPublicListCandidates(BOUND, criteria, null, 50));

		List<String> walked = walkedTwoAtATime(criteria);

		List<String> expected = whole.stream()
				.sorted(Comparator.comparingLong(ListingPublicListPersistencePostgresTest::rentOf)
						.thenComparing(LIST_ORDER))
				.map(PublicListCandidate::code).toList();
		assertAll(
				() -> assertEquals(seeded.stream().map(this::code).sorted().toList(), sorted(whole),
						"the seven rows, no other"),
				() -> assertEquals(List.of(5_000_000L, 6_000_000L, 6_500_000L, 6_500_000L, 6_500_000L, 6_500_000L,
						7_000_000L), whole.stream().map(ListingPublicListPersistencePostgresTest::rentOf).toList(),
						"rent ascending"),
				() -> assertEquals(expected, codes(whole), "then the default order"),
				() -> assertEquals(codes(whole), walked, "every row once, in order"));
	}

	/** S8-AC-3 (BR-4 order 3): the same seven rows, rent descending, then the default order, without a gap or a repeat. */
	@Test
	void findPublicListCandidates_rentDescKeyset_noGapNoRepeat() {
		List<String> seeded = sevenWithEqualRents();
		PublicListCriteria criteria = new PublicListCriteria(null, List.of(), null, null, PublicListOrder.RENT_DESC);
		List<PublicListCandidate> whole = tx(() -> listings.findPublicListCandidates(BOUND, criteria, null, 50));

		List<String> walked = walkedTwoAtATime(criteria);

		List<String> expected = whole.stream()
				.sorted(Comparator.comparingLong(ListingPublicListPersistencePostgresTest::rentOf).reversed()
						.thenComparing(LIST_ORDER))
				.map(PublicListCandidate::code).toList();
		assertAll(
				() -> assertEquals(seeded.stream().map(this::code).sorted().toList(), sorted(whole),
						"the seven rows, no other"),
				() -> assertEquals(List.of(7_000_000L, 6_500_000L, 6_500_000L, 6_500_000L, 6_500_000L, 6_000_000L,
						5_000_000L), whole.stream().map(ListingPublicListPersistencePostgresTest::rentOf).toList(),
						"rent descending"),
				() -> assertEquals(expected, codes(whole), "then the default order"),
				() -> assertEquals(codes(whole), walked, "every row once, in order"));
	}

	/**
	 * S9-AC-3 (BR-4, BR-5; SV-391 item 2): the ward filter holds on every chunk, not on the first alone. Three rows of
	 * another ward stand among the seven in each of the three orders; walked two at a time, only the seven of the ward
	 * come, each once and in the order asked for.
	 */
	@Test
	void findPublicListCandidates_placeWithCursor_noGapNoRepeat() {
		List<String> seeded = sevenWithEqualRents();
		threeOfAnotherWard();

		for (PublicListOrder order : PublicListOrder.values()) {
			PublicListCriteria criteria = new PublicListCriteria("48", List.of("20194"), null, null, order);
			List<PublicListCandidate> whole = read(criteria);

			List<String> walked = walkedTwoAtATime(criteria);

			assertAll(order.name(),
					() -> assertEquals(seeded.stream().map(this::code).sorted().toList(), sorted(whole),
							"the seven rows of the ward, no other"),
					() -> assertEquals(whole.stream().sorted(comparatorOf(order)).map(PublicListCandidate::code).toList(),
							walked, "every row of the ward once, in order"));
		}
	}

	/**
	 * listing-search E07-S9 spec S9-AC-1 (E07S9-D1; listing-search US-3 AC-2, BR-3): the published monthly rent lies
	 * between the bounds, both included; each bound works alone; a lower bound above the upper one matches nothing.
	 */
	@Test
	void findPublicListCandidates_rentRange_bothEndsInclusive() {
		Instant liveAt = now().plusSeconds(10);
		String justBelow = placed(shown(BOUND, liveAt), "48", "20194", 4_999_999);
		String lowest = placed(shown(BOUND, liveAt), "48", "20194", 5_000_000);
		String highest = placed(shown(BOUND, liveAt), "48", "20194", 7_999_999);
		String justAbove = placed(shown(BOUND, liveAt), "48", "20194", 8_000_000);

		assertAll(
				() -> assertEquals(sortedCodes(lowest, highest), sorted(read(rentsOf(5_000_000L, 7_999_999L)))),
				() -> assertEquals(sortedCodes(lowest, highest, justAbove), sorted(read(rentsOf(5_000_000L, null)))),
				() -> assertEquals(sortedCodes(justBelow, lowest, highest), sorted(read(rentsOf(null, 7_999_999L)))),
				() -> assertEquals(List.of(), codes(read(rentsOf(7_999_999L, 5_000_000L)))));
	}

	/**
	 * S9-AC-2, S9-AC-3 (BR-3 to BR-5): the ward and the rent range hold together on every chunk. Of the rows of
	 * {@link #findPublicListCandidates_placeWithCursor_noGapNoRepeat()}, only the five of the ward from 6,000,000 to
	 * 6,500,000 come, walked two at a time in each order, each once and in the order asked for.
	 */
	@Test
	void findPublicListCandidates_placeAndRentWithCursor_noGapNoRepeat() {
		sevenWithEqualRents();
		threeOfAnotherWard();

		for (PublicListOrder order : PublicListOrder.values()) {
			PublicListCriteria criteria = new PublicListCriteria("48", List.of("20194"), 6_000_000L, 6_500_000L, order);
			List<PublicListCandidate> whole = read(criteria);

			List<String> walked = walkedTwoAtATime(criteria);

			assertAll(order.name(),
					() -> assertEquals(List.of(6_000_000L, 6_500_000L, 6_500_000L, 6_500_000L, 6_500_000L),
							whole.stream().map(ListingPublicListPersistencePostgresTest::rentOf).sorted().toList(),
							"the five rows of the ward in the range, no other"),
					() -> assertEquals(whole.stream().sorted(comparatorOf(order)).map(PublicListCandidate::code).toList(),
							walked, "every matching row once, in order"));
		}
	}

	/** Every place in the default order, filtered by those rents alone. */
	private static PublicListCriteria rentsOf(Long fromOrNull, Long toOrNull) {
		return new PublicListCriteria(null, List.of(), fromOrNull, toOrNull, PublicListOrder.LATEST_CONFIRMED);
	}

	/**
	 * Three shown rows of ward 20195, on days and at rents that put at least one of them after the first two rows of
	 * ward 20194 in each order.
	 */
	private void threeOfAnotherWard() {
		Instant early = now().plusSeconds(10);
		placed(shown(BOUND.plusDays(2), early), "48", "20195", 5_500_000);
		placed(shown(BOUND.plusDays(1), early), "48", "20195", 6_500_000);
		placed(shown(BOUND, early), "48", "20195", 7_500_000);
	}

	/** The order asked for, said here by the test: the rent first in the two rent orders, then the default order. */
	private static Comparator<PublicListCandidate> comparatorOf(PublicListOrder order) {
		Comparator<PublicListCandidate> byRent = Comparator
				.comparingLong(ListingPublicListPersistencePostgresTest::rentOf);
		return switch (order) {
			case LATEST_CONFIRMED -> LIST_ORDER;
			case RENT_ASC -> byRent.thenComparing(LIST_ORDER);
			case RENT_DESC -> byRent.reversed().thenComparing(LIST_ORDER);
		};
	}

	/**
	 * Seven shown rows: four at 6,500,000 on three confirmation dates and two live times (two of them alike in both, so
	 * the code decides), and one each at 5,000,000, 6,000,000 and 7,000,000.
	 */
	private List<String> sevenWithEqualRents() {
		Instant early = now().plusSeconds(10);
		Instant late = early.plusSeconds(60);
		return List.of(
				placed(shown(BOUND.plusDays(1), early), "48", "20194", 6_500_000),
				placed(shown(BOUND.plusDays(3), early), "48", "20194", 6_500_000),
				placed(shown(BOUND.plusDays(3), late), "48", "20194", 6_500_000),
				placed(shown(BOUND.plusDays(3), early), "48", "20194", 6_500_000),
				placed(shown(BOUND, late), "48", "20194", 6_000_000),
				placed(shown(BOUND.plusDays(2), early), "48", "20194", 7_000_000),
				placed(shown(BOUND.plusDays(2), late), "48", "20194", 5_000_000));
	}

	/** The codes read with {@code limit} 2 from each chunk's last until a short chunk. */
	private List<String> walkedTwoAtATime(PublicListCriteria criteria) {
		List<String> walked = new ArrayList<>();
		PublicListCursor cursor = null;
		while (true) {
			PublicListCursor after = cursor;
			List<PublicListCandidate> chunk = tx(() -> listings.findPublicListCandidates(BOUND, criteria, after, 2));
			assertTrue(chunk.size() <= 2, "a chunk holds at most its limit");
			walked.addAll(codes(chunk));
			if (chunk.size() < 2) {
				return walked;
			}
			cursor = PublicListCursor.after(chunk.getLast());
		}
	}

	/**
	 * listing-search E07-S8 spec 7.7 (E07S8-P17): the publication's place and rent set after the put live, both place
	 * codes together or both null (ck_listing_publications_place). Read here by the repository alone, which reads no ward
	 * of the catalog and runs no display rule.
	 */
	private String placed(String listingId, String provinceOrNull, String wardOrNull, long monthlyRent) {
		assertEquals(1, jdbc.update("UPDATE listing_publications SET province_code = ?, ward_code = ?, monthly_rent = ?"
				+ " WHERE listing_id = ?", provinceOrNull, wardOrNull, monthlyRent, listingId));
		return listingId;
	}

	private List<PublicListCandidate> read(PublicListCriteria criteria) {
		return tx(() -> listings.findPublicListCandidates(BOUND, criteria, null, 50));
	}

	private List<String> sortedCodes(String... listingIds) {
		return List.of(listingIds).stream().map(this::code).sorted().toList();
	}

	private static List<String> sorted(List<PublicListCandidate> candidates) {
		return codes(candidates).stream().sorted().toList();
	}

	/** The published monthly rent of a candidate, the first key of the two rent orders. */
	private static long rentOf(PublicListCandidate candidate) {
		return candidate.publishedTerms().monthlyRent();
	}

	/** The candidate the existing reads describe: the row as findRow reads it, the terms as findPublication reads them. */
	private PublicListCandidate expectedCandidate(String listingId, LocalDate confirmedOn) {
		return tx(() -> new PublicListCandidate(listings.findRow(listingId).orElseThrow(),
				listings.findPublication(code(listingId)).orElseThrow().terms(), new FreshnessSummary(confirmedOn, true),
				code(listingId), wentLiveAt(listingId)));
	}

	private static List<String> codes(List<PublicListCandidate> candidates) {
		return candidates.stream().map(PublicListCandidate::code).toList();
	}

	/**
	 * A listing put live at {@code liveAt} with these fees, then stored Published with a valid confirmation of that date
	 * as its latest record.
	 */
	private String shown(LocalDate confirmedOn, Instant liveAt, String... feeNames) {
		String listingId = liveListing(ids.generateId(), liveAt, feeNames);
		jdbc.update("UPDATE listings SET state = 'PUBLISHED', freshness_confirmed_on = ?, freshness_latest_valid = true"
				+ " WHERE id = ?", java.sql.Date.valueOf(confirmedOn), listingId);
		return listingId;
	}

	/** A listing with its revision 1 put live by the Sale's command at that time, so it has a publication row. */
	private String liveListing(String listingId, Instant liveAt, String... feeNames) {
		insertListingRow(listingId, "UNPUBLISHED");
		insertFull(listingId, 1, feeNames);
		tx(() -> {
			Listing listing = listings.findForPutLive(listingId, 1).orElseThrow();
			assertEquals(List.of(), listing.tryPutLive(1, holding(listing, liveAt), PutLiveMoment.SALE_COMMAND,
					ids.generateId(), liveAt, ids.generateId(), ids.generateId()));
			listings.update(listing);
			return null;
		});
		return listingId;
	}

	/** Every display condition holding for revision 1: its own terms in effect, available, confirmed that day. */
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
