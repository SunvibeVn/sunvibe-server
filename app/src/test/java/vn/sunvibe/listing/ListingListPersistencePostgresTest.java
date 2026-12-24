package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import java.util.Set;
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
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.RevisionTerms;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingListCandidate;
import vn.sunvibe.listing.core.domain.repository.ListingListCriteria;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The internal list's two reads on a real PostgreSQL (listing-publish E06-S16a spec E06S16a-D4 to D6, ST-6): the
 * candidates in listing id descending order below the cursor, each condition of the criteria alone and two together, the
 * freshness and reconfirmation bounds at their days, the live terms with their fees and the publication flag, the
 * open-mark condition equal to {@code findMarkedListingIds}; the history in (time, id) descending order after a row of
 * the listing only. The annotations are those of {@link ListingArchivePersistencePostgresTest}, so this class shares its
 * context; its rows are seeded by SQL, times from the JVM clock. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingListPersistencePostgresTest {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final String TITLE = "Phòng trọ mới gần chợ Hải Châu";
	/** Larger than the rows of any context sharing this database: the fixtures, the newest ids, come first. */
	private static final int ALL = 1_000;
	private static final LocalDate BOUND = LocalDate.of(2026, 12, 4);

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

	/** E06S16a-D4: id descending, bounded, strictly below the cursor; the fixtures go in in ascending id order. */
	@Test
	void findListCandidates_orderLimitBefore_newestFirst() {
		List<String> mine = sortedIds(4);
		for (String id : mine) {
			insertListingRow(id, "UNPUBLISHED", ids.generateId(), now());
		}
		// the highest id of the newest fixture's millisecond (the first ten characters): above every fixture and below any
		// fixed test id another class may have left; a generated id can fall into that millisecond with a lower random part
		String ceiling = mine.get(3).substring(0, 10) + "Z".repeat(16);

		List<String> all = candidateIds(tx(() -> listings.findListCandidates(ListingListCriteria.NONE, null, ALL)));

		assertAll(
				() -> assertEquals(List.of(mine.get(3), mine.get(2), mine.get(1), mine.get(0)),
						all.stream().filter(mine::contains).toList()),
				() -> assertEquals(all.stream().sorted(Comparator.reverseOrder()).toList(), all),
				() -> assertEquals(List.of(mine.get(3), mine.get(2)),
						candidateIds(tx(() -> listings.findListCandidates(ListingListCriteria.NONE, ceiling, 2)))),
				() -> assertEquals(List.of(mine.get(1), mine.get(0)),
						candidateIds(tx(() -> listings.findListCandidates(ListingListCriteria.NONE, mine.get(2), 2)))));
	}

	/** E06S16a-D5: each condition alone keeps the row that meets it and drops the one that does not. */
	@Test
	void findListCandidates_eachCondition_alone() {
		String paused = insertListingRow("PAUSED", ids.generateId(), now());
		String published = insertListingRow("PUBLISHED", ids.generateId(), now());
		String archived = insertListingRow("ARCHIVED", ids.generateId(), now());
		String withRow = insertListingRow("PUBLISHED", ids.generateId(), now());
		insertPublication(withRow);
		String live = insertListingRow("PUBLISHED", ids.generateId(), now());
		insertRevision(live, 1, "LIVE");
		String approved = insertListingRow("UNPUBLISHED", ids.generateId(), now());
		insertRevision(approved, 1, "APPROVED");
		String unit = ids.generateId();
		Instant base = now().minusSeconds(600);
		String takenDown = insertListingRow("URGENTLY_UNPUBLISHED", unit, base);
		String marked = insertListingRow("UNPUBLISHED", unit, base.plusSeconds(10));
		insertTakedown(takenDown, base.plusSeconds(5), null);

		assertAll(
				() -> assertEquals(Set.of(paused), selected(criteria(ListingState.PAUSED), Set.of(paused, published))),
				() -> assertEquals(Set.of(published), selected(new ListingListCriteria(null, true, false, false, null,
						null, null), Set.of(published, archived))),
				() -> assertEquals(Set.of(withRow), selected(new ListingListCriteria(null, false, true, false, null, null,
						null), Set.of(withRow, published))),
				() -> assertEquals(Set.of(live), selected(new ListingListCriteria(null, false, false, true, null, null,
						null), Set.of(live, approved))),
				() -> assertEquals(Set.of(marked), selected(marked(true), Set.of(takenDown, marked))),
				() -> assertEquals(Set.of(takenDown), selected(marked(false), Set.of(takenDown, marked))));
	}

	/** E06S16a-D5: the rows whose freshness does not hold on the bound, at the bound's day and with null columns. */
	@Test
	void findListCandidates_freshnessCondition_boundaryRows() {
		String onBound = freshListing(BOUND, true);
		String dayBefore = freshListing(BOUND.minusDays(1), true);
		String invalid = freshListing(BOUND, false);
		String none = freshListing(null, null);
		String dayAfter = freshListing(BOUND.plusDays(1), true);

		assertEquals(Set.of(dayBefore, invalid, none), selected(new ListingListCriteria(null, false, false, false, BOUND,
				null, null), Set.of(onBound, dayBefore, invalid, none, dayAfter)));
	}

	/** E06S16a-D5: the rows confirmed on or before the reconfirmation bound; the day after and no date are not. */
	@Test
	void findListCandidates_reconfirmationBound_onAndAfterItsDay() {
		String onBound = freshListing(BOUND, true);
		String dayAfter = freshListing(BOUND.plusDays(1), true);
		String none = freshListing(null, null);

		assertEquals(Set.of(onBound), selected(new ListingListCriteria(null, false, false, false, null, BOUND, null),
				Set.of(onBound, dayAfter, none)));
	}

	/** E06S16a-D5: two conditions combine with AND. */
	@Test
	void findListCandidates_twoConditions_both() {
		String both = insertListingRow("PUBLISHED", ids.generateId(), now());
		insertPublication(both);
		String stateOnly = insertListingRow("PUBLISHED", ids.generateId(), now());
		String rowOnly = insertListingRow("PAUSED", ids.generateId(), now());
		insertPublication(rowOnly);

		assertEquals(Set.of(both), selected(new ListingListCriteria(ListingState.PUBLISHED, false, true, false, null,
				null, null), Set.of(both, stateOnly, rowOnly)));
	}

	/**
	 * E06S16a-D4: the live revision's terms as the put live reads them, fees in fee number order; the publication flag;
	 * no terms without a live revision.
	 */
	@Test
	void findListCandidates_liveTermsAndPublished_mapped() {
		String withRow = insertListingRow("PUBLISHED", ids.generateId(), now());
		String liveRevision = insertRevision(withRow, 1, "LIVE");
		insertFee(liveRevision, 2, "Nước", "INCLUDED", null, null);
		insertFee(liveRevision, 1, "Điện", "AMOUNT", 3500L, "PER_KWH");
		insertPublication(withRow);
		String withoutRow = insertListingRow("PAUSED", ids.generateId(), now());
		insertRevision(withoutRow, 1, "LIVE");
		String notLive = insertListingRow("UNPUBLISHED", ids.generateId(), now());
		insertRevision(notLive, 1, "APPROVED");

		Map<String, ListingListCandidate> answer = tx(() -> listings.findListCandidates(ListingListCriteria.NONE, null,
				ALL)).stream().collect(Collectors.toMap(candidate -> candidate.row().listingId(), Function.identity()));
		RevisionTerms putLiveTerms = tx(() -> listings.findForPutLive(withRow, null).orElseThrow().revisions().stream()
				.filter(revision -> revision.status() == RevisionStatus.LIVE).findFirst()
				.map(ListingRevision::termsOrNull).orElseThrow());

		assertAll(
				() -> assertEquals(putLiveTerms, answer.get(withRow).liveTermsOrNull()),
				() -> assertEquals(List.of("Điện", "Nước"),
						answer.get(withRow).liveTermsOrNull().fees().stream().map(RevisionTerms.Fee::name).toList()),
				() -> assertEquals(8_000_000L, answer.get(withRow).liveTermsOrNull().monthlyRent()),
				() -> assertTrue(answer.get(withRow).published()),
				() -> assertFalse(answer.get(withoutRow).published()),
				() -> assertEquals(List.of(), answer.get(withoutRow).liveTermsOrNull().fees()),
				() -> assertNull(answer.get(notLive).liveTermsOrNull()),
				() -> assertEquals(ListingState.UNPUBLISHED, answer.get(notLive).row().storedState()),
				() -> assertNull(answer.get(notLive).freshness().confirmedOnOrNull()));
	}

	/** E06S16a-D5: the open-mark condition selects exactly what findMarkedListingIds answers, and its negation the rest. */
	@Test
	void findListCandidates_takedownMarked_parityWithMarkedIds() {
		String unit = ids.generateId();
		Instant base = now().minusSeconds(600);
		String takenDown = insertListingRow("URGENTLY_UNPUBLISHED", unit, base);
		String marked = insertListingRow("UNPUBLISHED", unit, base.plusSeconds(10));
		String otherUnit = insertListingRow("UNPUBLISHED", ids.generateId(), base.plusSeconds(20));
		insertTakedown(takenDown, base.plusSeconds(5), null);
		String handledUnit = ids.generateId();
		String handledFirst = insertListingRow("URGENTLY_UNPUBLISHED", handledUnit, base);
		String handledLater = insertListingRow("PUBLISHED", handledUnit, base.plusSeconds(10));
		insertHandling(insertTakedown(handledFirst, base.plusSeconds(5), null), handledLater, 1);
		Set<String> fixtures = Set.of(takenDown, marked, otherUnit, handledFirst, handledLater);

		Set<String> markedIds = tx(() -> listings.findMarkedListingIds(List.copyOf(fixtures)));

		assertAll(
				() -> assertEquals(Set.of(marked), markedIds),
				() -> assertEquals(markedIds, selected(marked(true), fixtures)),
				() -> assertEquals(fixtures.stream().filter(id -> !markedIds.contains(id)).collect(Collectors.toSet()),
						selected(marked(false), fixtures)));
	}

	/** E06S16a-D6: (time, id) descending, bounded, the page after a row of the listing; no other listing's row. */
	@Test
	void findHistory_orderLimitCursor_ownRowsOnly() {
		String listingId = insertListingRow("UNPUBLISHED", ids.generateId(), now());
		String other = insertListingRow("UNPUBLISHED", ids.generateId(), now());
		Instant base = now().minusSeconds(300);
		List<String> sameTime = sortedIds(2);
		ListingHistoryEntry first = insertHistory(ids.generateId(), listingId, ListingHistoryAction.CREATED, null,
				base);
		ListingHistoryEntry second = insertHistory(ids.generateId(), listingId, ListingHistoryAction.REVISION_SUBMITTED,
				1, base.plusSeconds(10));
		ListingHistoryEntry third = insertHistory(sameTime.get(0), listingId, ListingHistoryAction.REVISION_APPROVED, 1,
				base.plusSeconds(20));
		ListingHistoryEntry fourth = insertHistory(sameTime.get(1), listingId, ListingHistoryAction.REVISION_PUT_LIVE, 1,
				base.plusSeconds(20));
		insertHistory(ids.generateId(), other, ListingHistoryAction.CREATED, null, base.plusSeconds(5));

		assertAll(
				() -> assertEquals(List.of(fourth, third, second, first),
						tx(() -> listings.findHistory(listingId, null, 50))),
				() -> assertEquals(List.of(fourth, third), tx(() -> listings.findHistory(listingId, null, 2))),
				() -> assertEquals(List.of(second, first), tx(() -> listings.findHistory(listingId, third.id(), 50))),
				() -> assertEquals(List.of(third), tx(() -> listings.findHistory(listingId, fourth.id(), 1))),
				() -> assertEquals(List.of(), tx(() -> listings.findHistory(listingId, first.id(), 50))));
	}

	/** E06S16a-D6: another listing's row, written after every row of this one, and an unknown id each give no row. */
	@Test
	void findHistory_foreignOrUnknownCursor_noRow() {
		String listingId = insertListingRow("UNPUBLISHED", ids.generateId(), now());
		String other = insertListingRow("UNPUBLISHED", ids.generateId(), now());
		Instant base = now().minusSeconds(300);
		insertHistory(ids.generateId(), listingId, ListingHistoryAction.CREATED, null, base);
		insertHistory(ids.generateId(), listingId, ListingHistoryAction.REVISION_SUBMITTED, 1, base.plusSeconds(10));
		ListingHistoryEntry foreign = insertHistory(ids.generateId(), other, ListingHistoryAction.CREATED, null,
				base.plusSeconds(60));

		assertAll(
				() -> assertEquals(List.of(), tx(() -> listings.findHistory(listingId, foreign.id(), 50))),
				() -> assertEquals(List.of(), tx(() -> listings.findHistory(listingId, ids.generateId(), 50))));
	}

	/** The ids among the fixtures that the criteria select. */
	private Set<String> selected(ListingListCriteria criteria, Set<String> fixtures) {
		return candidateIds(tx(() -> listings.findListCandidates(criteria, null, ALL))).stream()
				.filter(fixtures::contains).collect(Collectors.toSet());
	}

	private static ListingListCriteria criteria(ListingState state) {
		return new ListingListCriteria(state, false, false, false, null, null, null);
	}

	private static ListingListCriteria marked(boolean marked) {
		return new ListingListCriteria(null, false, false, false, null, null, marked);
	}

	private static List<String> candidateIds(List<ListingListCandidate> candidates) {
		return candidates.stream().map(candidate -> candidate.row().listingId()).toList();
	}

	/** An Unpublished listing with the freshness columns given. */
	private String freshListing(LocalDate confirmedOnOrNull, Boolean latestValidOrNull) {
		String listingId = insertListingRow("UNPUBLISHED", ids.generateId(), now());
		jdbc.update("UPDATE listings SET freshness_confirmed_on = ?, freshness_latest_valid = ? WHERE id = ?",
				confirmedOnOrNull == null ? null : java.sql.Date.valueOf(confirmedOnOrNull), latestValidOrNull, listingId);
		return listingId;
	}

	private ListingHistoryEntry insertHistory(String id, String listingId, ListingHistoryAction action,
			Integer revisionNoOrNull, Instant occurredAt) {
		String actorOrNull = action == ListingHistoryAction.CREATED ? null : ids.generateId();
		jdbc.update("INSERT INTO listing_history (id, listing_id, action, revision_no, actor_user_id, occurred_at)"
				+ " VALUES (?, ?, ?, ?, ?, ?)", id, listingId, action.name(), revisionNoOrNull, actorOrNull,
				Timestamp.from(occurredAt));
		return new ListingHistoryEntry(id, action, revisionNoOrNull, actorOrNull, occurredAt);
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

	private String insertTakedown(String listingId, Instant takenDownAt, Instant reinstatedAtOrNull) {
		String id = ids.generateId();
		jdbc.update("INSERT INTO listing_takedowns (id, listing_id, reason_group, note, taken_down_by, taken_down_at,"
				+ " state_before, reinstated_by, reinstated_at, reinstatement_note) VALUES (?, ?, 'COMPLAINT', 'Khiếu nại', ?,"
				+ " ?, 'PUBLISHED', ?, ?, ?)", id, listingId, ids.generateId(), Timestamp.from(takenDownAt),
				reinstatedAtOrNull == null ? null : ids.generateId(),
				reinstatedAtOrNull == null ? null : Timestamp.from(reinstatedAtOrNull),
				reinstatedAtOrNull == null ? null : "Đã xong");
		return id;
	}

	private void insertHandling(String takedownId, String listingId, int revisionNo) {
		jdbc.update("INSERT INTO listing_takedown_handlings (takedown_id, listing_id, revision_no, note, handled_by,"
				+ " handled_at) VALUES (?, ?, ?, 'Đã xử lý', ?, ?)", takedownId, listingId, revisionNo, ids.generateId(),
				Timestamp.from(now()));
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

	private String insertListingRow(String state, String unitId, Instant createdAt) {
		return insertListingRow(ids.generateId(), state, unitId, createdAt);
	}

	/** A listings row written with SQL only, on its own agreement, of the unit and creation time given. */
	private String insertListingRow(String id, String state, String unitId, Instant createdAt) {
		created.add(id);
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
						+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, ?, ?, ?, ?)",
				id, ListingCode.draw(RANDOM).value(), unitId, ids.generateId(), state, ids.generateId(),
				Timestamp.from(createdAt), Timestamp.from(createdAt));
		return id;
	}

	private List<String> sortedIds(int size) {
		List<String> generated = new ArrayList<>();
		for (int i = 0; i < size; i++) {
			generated.add(ids.generateId());
		}
		return generated.stream().sorted().toList();
	}

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}
}
