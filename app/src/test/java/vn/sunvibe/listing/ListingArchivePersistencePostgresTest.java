package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
import vn.sunvibe.listing.core.domain.exception.ListingChangedException;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveRecord;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.ReviewCheck;
import vn.sunvibe.listing.core.domain.model.listing.RevisionDecision;
import vn.sunvibe.listing.core.domain.model.listing.StopNote;
import vn.sunvibe.listing.core.domain.model.listing.TakedownMark;
import vn.sunvibe.listing.core.domain.model.listing.TakedownReasonGroup;
import vn.sunvibe.listing.core.domain.repository.EarlierListing;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.listing.core.domain.repository.TakedownEntry;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The archive and takedown-mark persistence on a real PostgreSQL (listing-publish E06-S9 spec E06S9-D4, D5, D10 to D12,
 * D17, ST-13; plan E06S9-P7): an archive written inside the listing's guarded write with its record, the cancelled
 * revisions, the deleted publication and fingerprint rows and the history; the handlings written with the decision; the
 * primary keys' refusals answered as a concurrent change with the whole write rolled back; and the nine reads of the
 * archive, the marks, the earlier listings, the takedowns and the open-takedown listings. The annotations are those of
 * {@link ListingStopPersistencePostgresTest}, so this class shares its context; its rows are seeded by SQL first
 * (testing.md), times from the JVM clock. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingArchivePersistencePostgresTest {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final String TITLE = "Phòng trọ mới gần chợ Hải Châu";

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
			jdbc.update("DELETE FROM listing_revision_reviews WHERE revision_id IN"
					+ " (SELECT id FROM listing_revisions WHERE listing_id = ?)", id);
			jdbc.update("DELETE FROM listing_revision_fees WHERE revision_id IN"
					+ " (SELECT id FROM listing_revisions WHERE listing_id = ?)", id);
			jdbc.update("DELETE FROM listing_history WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listings WHERE id = ?", id);
		}
		created.clear();
	}

	/** E06S9-D4, D5: the archive of a Published listing with Live 1 and Pending review 2, in one guarded write. */
	@Test
	void update_archive_rowRecordRevisionsPublicationFingerprint() {
		String listingId = publishedWithPublicationRow();
		insertRevision(listingId, 2, "PENDING_REVIEW");
		jdbc.update("INSERT INTO listing_public_fingerprints (listing_id, visible, listing_row_version, evaluated_at)"
				+ " VALUES (?, true, 1, ?)", listingId, Timestamp.from(now()));
		String sale = ids.generateId();
		Instant archivedAt = now();

		tx(() -> {
			Listing listing = listings.findForArchive(listingId).orElseThrow();
			listing.archive(ArchiveReasonGroup.UNIT_LET, StopNote.of("Căn đã cho thuê"), sale, ids::generateId,
					archivedAt);
			listings.update(listing);
			return null;
		});

		assertAll(
				() -> assertEquals(List.of("ARCHIVED", "2"), listingRow(listingId)),
				() -> assertEquals("UNIT_LET Căn đã cho thuê " + sale + " PUBLISHED", archiveRow(listingId)),
				() -> assertEquals(archivedAt, jdbc.queryForObject("SELECT archived_at FROM listing_archives"
						+ " WHERE listing_id = ?", Timestamp.class, listingId).toInstant()),
				() -> assertEquals(List.of("1 LIVE", "2 CANCELLED"), revisionStatuses(listingId)),
				() -> assertEquals(0, count("SELECT count(*) FROM listing_publications WHERE listing_id = ?", listingId)),
				() -> assertEquals(0, count("SELECT count(*) FROM listing_public_fingerprints WHERE listing_id = ?",
						listingId)),
				() -> assertEquals(List.of("LISTING_ARCHIVED - " + sale, "REVISION_CANCELLED_ON_ARCHIVE 2 " + sale),
						historyAfterResume(listingId)));
	}

	/** E06S9-D4: an archive row already there is a concurrent change; the listing row and its revisions roll back. */
	@Test
	void update_archiveRowExists_listingChanged() {
		String listingId = insertListingRow("PUBLISHED", ids.generateId(), now());
		insertRevision(listingId, 1, "LIVE");
		insertRevision(listingId, 2, "APPROVED");
		insertArchive(listingId, "AGREEMENT_ENDED", null, null, "PUBLISHED");

		assertThrows(ListingChangedException.class, () -> tx(() -> {
			Listing listing = listings.findForArchive(listingId).orElseThrow();
			listing.archive(ArchiveReasonGroup.OTHER, null, ids.generateId(), ids::generateId, now());
			listings.update(listing);
			return null;
		}));

		assertEquals(List.of("PUBLISHED", "0"), listingRow(listingId));
		assertEquals(List.of("1 LIVE", "2 APPROVED"), revisionStatuses(listingId));
		assertEquals("AGREEMENT_ENDED - - PUBLISHED", archiveRow(listingId));
		assertEquals(0, count("SELECT count(*) FROM listing_history WHERE listing_id = ?", listingId));
	}

	/** E06S9-D11: one handling row per mark, written with the decision of the approval. */
	@Test
	void update_handlings_insertedWithTheDecision() {
		String unit = ids.generateId();
		String marked = insertListingRow("URGENTLY_UNPUBLISHED", unit, now().minusSeconds(60));
		String takedownId = insertTakedown(marked, now().minusSeconds(50), null);
		String approving = insertListingRow("UNPUBLISHED", unit, now());
		insertRevision(approving, 1, "PENDING_REVIEW");
		String reviewer = ids.generateId();
		Instant decidedAt = now();

		tx(() -> {
			Listing listing = listings.findForReview(approving, 1).orElseThrow();
			ListingRevision target = listing.revision(1).orElseThrow();
			listing.decide(1, RevisionDecision.approved(target.id(), 1, ReviewCheck.VERSION_1, reviewer, decidedAt),
					ids.generateId(), ids.generateId(), decidedAt);
			listing.handleTakedownMarks(1, List.of(markOf(takedownId, marked)), StopNote.of("Đã xác minh"), reviewer,
					ids.generateId(), decidedAt);
			listings.update(listing);
			return null;
		});

		assertAll(
				() -> assertEquals(takedownId + " " + approving + " 1 Đã xác minh " + reviewer,
						jdbc.queryForObject("SELECT takedown_id || ' ' || listing_id || ' ' || revision_no || ' ' || note"
								+ " || ' ' || handled_by FROM listing_takedown_handlings WHERE takedown_id = ?", String.class,
								takedownId)),
				() -> assertEquals(decidedAt, jdbc.queryForObject("SELECT handled_at FROM listing_takedown_handlings"
						+ " WHERE takedown_id = ?", Timestamp.class, takedownId).toInstant()),
				() -> assertEquals(1, count("SELECT count(*) FROM listing_revision_reviews r JOIN listing_revisions v"
						+ " ON v.id = r.revision_id WHERE v.listing_id = ?", approving)),
				() -> assertEquals(1, count("SELECT count(*) FROM listing_history WHERE listing_id = ?"
						+ " AND action = 'TAKEDOWN_MARKS_HANDLED' AND revision_no = 1", approving)),
				() -> assertEquals(List.of(), tx(() -> listings.findOpenTakedownMarks(approving))));
	}

	/** E06S9-D11: a takedown handled meanwhile is a concurrent change; the decision rolls back with it. */
	@Test
	void update_takedownAlreadyHandled_listingChanged() {
		String unit = ids.generateId();
		String marked = insertListingRow("URGENTLY_UNPUBLISHED", unit, now().minusSeconds(60));
		String takedownId = insertTakedown(marked, now().minusSeconds(50), null);
		String approving = insertListingRow("UNPUBLISHED", unit, now());
		insertRevision(approving, 1, "PENDING_REVIEW");
		String elsewhere = insertListingRow("UNPUBLISHED", ids.generateId(), now());
		insertHandling(takedownId, elsewhere, 1);

		assertThrows(ListingChangedException.class, () -> tx(() -> {
			Listing listing = listings.findForReview(approving, 1).orElseThrow();
			ListingRevision target = listing.revision(1).orElseThrow();
			String reviewer = ids.generateId();
			listing.decide(1, RevisionDecision.approved(target.id(), 1, ReviewCheck.VERSION_1, reviewer, now()),
					ids.generateId(), ids.generateId(), now());
			listing.handleTakedownMarks(1, List.of(markOf(takedownId, marked)), StopNote.of("Đã xác minh"), reviewer,
					ids.generateId(), now());
			listings.update(listing);
			return null;
		}));

		assertEquals(List.of("UNPUBLISHED", "0"), listingRow(approving));
		assertEquals(List.of("1 PENDING_REVIEW"), revisionStatuses(approving));
		assertEquals(0, count("SELECT count(*) FROM listing_revision_reviews r JOIN listing_revisions v"
				+ " ON v.id = r.revision_id WHERE v.listing_id = ?", approving));
		assertEquals(elsewhere, jdbc.queryForObject("SELECT listing_id FROM listing_takedown_handlings"
				+ " WHERE takedown_id = ?", String.class, takedownId));
	}

	/** E06S9-D5: the working set is every Draft, Pending review, Approved and Live revision, with the greatest number. */
	@Test
	void findForArchive_workingSet_draftPendingApprovedLive() {
		String pendingSet = insertListingRow("PUBLISHED", ids.generateId(), now());
		insertRevision(pendingSet, 1, "LIVE");
		insertRevision(pendingSet, 2, "APPROVED");
		insertRevision(pendingSet, 3, "NEEDS_CHANGES");
		insertRevision(pendingSet, 4, "PENDING_REVIEW");
		String draftSet = insertListingRow("UNPUBLISHED", ids.generateId(), now());
		insertRevision(draftSet, 1, "REJECTED");
		insertDraft(draftSet, 2);

		Listing pending = tx(() -> listings.findForArchive(pendingSet)).orElseThrow();
		Listing draft = tx(() -> listings.findForArchive(draftSet)).orElseThrow();

		assertAll(
				() -> assertEquals(List.of(1, 2, 4), numbers(pending)),
				() -> assertEquals(4, pending.newestRevisionNo()),
				() -> assertEquals(List.of(2), numbers(draft)),
				() -> assertEquals(2, draft.newestRevisionNo()),
				() -> assertEquals(Optional.empty(), tx(() -> listings.findForArchive(ids.generateId()))));
	}

	/** E06S9-D4: a person's and the system's stored records read back with their time to the microsecond. */
	@Test
	void findArchive_storedRecord_mapped() {
		String byPerson = insertListingRow("ARCHIVED", ids.generateId(), now());
		String bySystem = insertListingRow("ARCHIVED", ids.generateId(), now());
		String sale = ids.generateId();
		Instant at = now();
		jdbc.update("INSERT INTO listing_archives (listing_id, reason_group, note, archived_by, archived_at, state_before)"
				+ " VALUES (?, 'OTHER', 'Ghi chú riêng', ?, ?, 'PAUSED')", byPerson, sale, Timestamp.from(at));
		jdbc.update("INSERT INTO listing_archives (listing_id, reason_group, note, archived_by, archived_at, state_before)"
				+ " VALUES (?, 'AGREEMENT_ENDED', NULL, NULL, ?, 'URGENTLY_UNPUBLISHED')", bySystem, Timestamp.from(at));

		assertAll(
				() -> assertEquals(Optional.of(ArchiveRecord.byPerson(byPerson, ArchiveReasonGroup.OTHER,
						StopNote.of("Ghi chú riêng"), sale, at, ListingState.PAUSED)), tx(() -> listings.findArchive(byPerson))),
				() -> assertEquals(Optional.of(ArchiveRecord.bySystem(bySystem, at, ListingState.URGENTLY_UNPUBLISHED)),
						tx(() -> listings.findArchive(bySystem))),
				() -> assertEquals(Optional.empty(), tx(() -> listings.findArchive(ids.generateId()))));
	}

	/** E06S9-D8: the unit's listings not stored as archived, in id order; another unit's left out. */
	@Test
	void findUnarchivedOfUnit_storedArchivedLeftOut() {
		String unit = ids.generateId();
		List<String> mine = sortedIds(3);
		insertListingRow(mine.get(0), "PUBLISHED", unit, now());
		insertListingRow(mine.get(1), "ARCHIVED", unit, now());
		insertListingRow(mine.get(2), "URGENTLY_UNPUBLISHED", unit, now());
		insertListingRow("PUBLISHED", ids.generateId(), now());

		assertEquals(List.of(mine.get(0), mine.get(2)), rowIds(tx(() -> listings.findUnarchivedOfUnit(unit))));
	}

	/** E06S9-D9: the keyset pages skip the stored archive, in id order, after the cursor, at most the limit. */
	@Test
	void findUnarchivedAfter_keysetSkipsArchived() {
		List<String> mine = sortedIds(4);
		insertListingRow(mine.get(0), "UNPUBLISHED", ids.generateId(), now());
		insertListingRow(mine.get(1), "ARCHIVED", ids.generateId(), now());
		insertListingRow(mine.get(2), "PUBLISHED", ids.generateId(), now());
		insertListingRow(mine.get(3), "PAUSED", ids.generateId(), now());

		List<String> first = rowIds(tx(() -> listings.findUnarchivedAfter(null, 1_000_000)));

		assertAll(
				() -> assertEquals(List.of(mine.get(2), mine.get(3)),
						rowIds(tx(() -> listings.findUnarchivedAfter(mine.get(0), 2)))),
				() -> assertEquals(List.of(mine.get(3)), rowIds(tx(() -> listings.findUnarchivedAfter(mine.get(2), 5)))),
				() -> assertEquals(first.stream().sorted().toList(), first),
				() -> assertEquals(List.of(mine.get(0), mine.get(2), mine.get(3)),
						first.stream().filter(mine::contains).toList()));
	}

	/**
	 * E06S9-D10: the open, unhandled takedowns of the unit and mode's listings created before, by (time, id); a
	 * reinstated, a handled, a later listing's and another unit's takedown left out.
	 */
	@Test
	void findOpenTakedownMarks_earlierOpenUnhandledOnly() {
		String unit = ids.generateId();
		Instant base = now().minusSeconds(600);
		String first = insertListingRow("URGENTLY_UNPUBLISHED", unit, base);
		String reinstated = insertListingRow("PUBLISHED", unit, base.plusSeconds(10));
		String handled = insertListingRow("URGENTLY_UNPUBLISHED", unit, base.plusSeconds(20));
		String fourth = insertListingRow("ARCHIVED", unit, base.plusSeconds(30));
		String marked = insertListingRow("UNPUBLISHED", unit, base.plusSeconds(40));
		String later = insertListingRow("URGENTLY_UNPUBLISHED", unit, base.plusSeconds(50));
		String otherUnit = insertListingRow("URGENTLY_UNPUBLISHED", ids.generateId(), base);
		String firstTakedown = insertTakedown(first, base.plusSeconds(35), null);
		insertTakedown(reinstated, base.plusSeconds(12), base.plusSeconds(14));
		String handledTakedown = insertTakedown(handled, base.plusSeconds(22), null);
		insertHandling(handledTakedown, later, 1);
		String fourthTakedown = insertTakedown(fourth, base.plusSeconds(31), null);
		insertTakedown(later, base.plusSeconds(52), null);
		insertTakedown(otherUnit, base.plusSeconds(5), null);

		List<TakedownMark> marks = tx(() -> listings.findOpenTakedownMarks(marked));

		assertAll(
				() -> assertEquals(List.of(fourthTakedown, firstTakedown),
						marks.stream().map(TakedownMark::takedownId).toList()),
				() -> assertEquals(new TakedownMark(fourthTakedown, fourth, ListingCode.of(codeOf(fourth)),
						TakedownReasonGroup.COMPLAINT, StopNote.of("Khiếu nại"), takenDownByOf(fourthTakedown),
						base.plusSeconds(31)), marks.getFirst()),
				() -> assertEquals(List.of(), tx(() -> listings.findOpenTakedownMarks(first))),
				() -> assertEquals(List.of(), tx(() -> listings.findOpenTakedownMarks(ids.generateId()))));
	}

	/** E06S9-D12: the queue's flag: only the listings given that hold a mark. */
	@Test
	void findMarkedListingIds_markedOnly() {
		String unit = ids.generateId();
		Instant base = now().minusSeconds(600);
		String takenDown = insertListingRow("URGENTLY_UNPUBLISHED", unit, base);
		String marked = insertListingRow("UNPUBLISHED", unit, base.plusSeconds(10));
		String otherUnit = insertListingRow("UNPUBLISHED", ids.generateId(), base.plusSeconds(20));
		insertTakedown(takenDown, base.plusSeconds(5), null);

		assertAll(
				() -> assertEquals(Set.of(marked), tx(() -> listings.findMarkedListingIds(List.of(takenDown, marked,
						otherUnit, ids.generateId())))),
				() -> assertEquals(Set.of(), tx(() -> listings.findMarkedListingIds(List.of()))));
	}

	/** E06S9-D12: the unit and mode's listings created before, newest first, bounded, each with its archive or none. */
	@Test
	void findEarlierListings_newestFirstBoundWithArchive() {
		String unit = ids.generateId();
		Instant base = now().minusSeconds(600);
		String oldest = insertListingRow("ARCHIVED", unit, base);
		String newer = insertListingRow("URGENTLY_UNPUBLISHED", unit, base.plusSeconds(10));
		String listing = insertListingRow("UNPUBLISHED", unit, base.plusSeconds(20));
		insertListingRow("UNPUBLISHED", unit, base.plusSeconds(30));
		insertListingRow("ARCHIVED", ids.generateId(), base);
		String sale = ids.generateId();
		insertArchive(oldest, "UNIT_LET", sale, "Đã cho thuê", "PUBLISHED");

		List<EarlierListing> earlier = tx(() -> listings.findEarlierListings(listing, 10));
		List<EarlierListing> bounded = tx(() -> listings.findEarlierListings(listing, 1));

		assertAll(
				() -> assertEquals(List.of(newer, oldest), earlier.stream().map(entry -> entry.row().listingId()).toList()),
				() -> assertEquals(null, earlier.get(0).archiveOrNull()),
				() -> assertEquals(ArchiveReasonGroup.UNIT_LET, earlier.get(1).archiveOrNull().reasonGroup()),
				() -> assertEquals(sale, earlier.get(1).archiveOrNull().archivedByOrNull()),
				() -> assertEquals(ListingState.ARCHIVED, earlier.get(1).row().storedState()),
				() -> assertEquals(List.of(newer), bounded.stream().map(entry -> entry.row().listingId()).toList()));
	}

	/** E06S9-D12: each listing's newest takedowns, bounded per listing, each with whether a handling covers it. */
	@Test
	void findTakedowns_perListingNewestFirstHandledFlag() {
		Instant base = now().minusSeconds(600);
		String many = insertListingRow("URGENTLY_UNPUBLISHED", ids.generateId(), base);
		String one = insertListingRow("PUBLISHED", ids.generateId(), base);
		String none = insertListingRow("PUBLISHED", ids.generateId(), base);
		insertTakedown(many, base.plusSeconds(10), base.plusSeconds(11));
		String middle = insertTakedown(many, base.plusSeconds(20), base.plusSeconds(21));
		String newest = insertTakedown(many, base.plusSeconds(30), null);
		insertHandling(newest, one, 1);
		String only = insertTakedown(one, base.plusSeconds(15), base.plusSeconds(16));

		Map<String, List<TakedownEntry>> answer = tx(() -> listings.findTakedowns(List.of(many, one, none), 2));

		assertAll(
				() -> assertEquals(Set.of(many, one), answer.keySet()),
				() -> assertEquals(List.of(newest + " open handled", middle + " reinstated unhandled"),
						entries(answer.get(many))),
				() -> assertEquals(List.of(only + " reinstated unhandled"), entries(answer.get(one))),
				() -> assertEquals(Map.of(), tx(() -> listings.findTakedowns(List.of(), 2))));
	}

	/** E06S9-D12: the listings with an open, unhandled takedown, by id descending, before the cursor, bounded. */
	@Test
	void findOpenTakedownListings_descendingKeysetUnhandledOnly() {
		List<String> mine = sortedIds(4);
		Instant base = now().minusSeconds(600);
		for (String id : mine) {
			insertListingRow(id, "URGENTLY_UNPUBLISHED", ids.generateId(), base);
		}
		insertTakedown(mine.get(0), base.plusSeconds(1), null);
		String handled = insertTakedown(mine.get(1), base.plusSeconds(2), null);
		insertHandling(handled, mine.get(0), 1);
		insertTakedown(mine.get(2), base.plusSeconds(3), base.plusSeconds(4));
		insertTakedown(mine.get(3), base.plusSeconds(5), null);

		List<String> all = rowIds(tx(() -> listings.findOpenTakedownListings(null, 1_000_000)));

		assertAll(
				() -> assertEquals(List.of(mine.get(3), mine.get(0)), all.stream().filter(mine::contains).toList()),
				() -> assertEquals(all.stream().sorted(java.util.Comparator.reverseOrder()).toList(), all),
				() -> assertEquals(List.of(mine.get(0)), rowIds(tx(() -> listings.findOpenTakedownListings(mine.get(3),
						1)))),
				() -> assertFalse(rowIds(tx(() -> listings.findOpenTakedownListings(mine.get(0), 1_000_000)))
						.contains(mine.get(0))),
				() -> assertTrue(all.contains(mine.get(3))));
	}

	/** A Published listing with Live 1 whose publication row a resume wrote (version 1), and its history cleared. */
	private String publishedWithPublicationRow() {
		String listingId = insertListingRow("PAUSED", ids.generateId(), now());
		insertRevision(listingId, 1, "LIVE");
		jdbc.update("INSERT INTO listing_pauses (id, listing_id, reason_group, note, paused_by, paused_at) VALUES"
				+ " (?, ?, 'OTHER', 'Tạm dừng', ?, ?)", ids.generateId(), listingId, ids.generateId(),
				Timestamp.from(now().minusSeconds(30)));
		tx(() -> {
			Listing listing = listings.findForPutLive(listingId, null).orElseThrow();
			listing.resume(listings.findOpenStops(listingId).pauseOrNull(), ids.generateId(), ids.generateId(), now());
			listings.update(listing);
			return null;
		});
		assertEquals(1, count("SELECT count(*) FROM listing_publications WHERE listing_id = ?", listingId));
		jdbc.update("DELETE FROM listing_history WHERE listing_id = ?", listingId);
		return listingId;
	}

	private static TakedownMark markOf(String takedownId, String listingId) {
		return new TakedownMark(takedownId, listingId, ListingCode.draw(RANDOM), TakedownReasonGroup.COMPLAINT,
				StopNote.of("Khiếu nại"), "01MARKACTOR000000000000001", Instant.now().truncatedTo(ChronoUnit.MICROS));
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

	private void insertArchive(String listingId, String group, String archivedBy, String note, String stateBefore) {
		jdbc.update("INSERT INTO listing_archives (listing_id, reason_group, note, archived_by, archived_at, state_before)"
				+ " VALUES (?, ?, ?, ?, ?, ?)", listingId, group, note, archivedBy, Timestamp.from(now()), stateBefore);
	}

	/** A revision with every column a submitted revision needs; went live a minute ago when Live. */
	private void insertRevision(String listingId, int number, String status) {
		Timestamp at = Timestamp.from(now().minusSeconds(60));
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at,"
				+ " updated_at, title, description, terms_source, terms_captured_at, terms_monthly_rent,"
				+ " terms_deposit_basis, terms_deposit_months, terms_minimum_term_months, terms_payment_period_months,"
				+ " unit_asset_type, unit_province_code, unit_province_name, unit_ward_code, unit_ward_name, unit_bedrooms,"
				+ " unit_bathrooms, unit_area_sqm, submitted_at, submitted_by, fee_names_checked, went_live_at) VALUES (?,"
				+ " ?, ?, ?, ?, ?, ?, ?, ?, 'IN_EFFECT', ?, 8000000, 'MONTHS', 2, 6, 1, 'APARTMENT', '48', 'Đà Nẵng',"
				+ " '20194', 'Phường Hải Châu', 2, 1, 32.5, ?, ?, true, ?)", ids.generateId(), listingId, number, status,
				ids.generateId(), at, at, TITLE, "Mô tả ".repeat(30), at, at, ids.generateId(),
				"LIVE".equals(status) ? at : null);
	}

	/** A Draft revision with the header columns only. */
	private void insertDraft(String listingId, int number) {
		Timestamp at = Timestamp.from(now());
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at,"
				+ " updated_at) VALUES (?, ?, ?, 'DRAFT', ?, ?, ?)", ids.generateId(), listingId, number, ids.generateId(),
				at, at);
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

	private String codeOf(String listingId) {
		return jdbc.queryForObject("SELECT code FROM listings WHERE id = ?", String.class, listingId);
	}

	private String takenDownByOf(String takedownId) {
		return jdbc.queryForObject("SELECT taken_down_by FROM listing_takedowns WHERE id = ?", String.class, takedownId);
	}

	private List<String> listingRow(String listingId) {
		Map<String, Object> row = jdbc.queryForMap("SELECT state, row_version FROM listings WHERE id = ?", listingId);
		return List.of(String.valueOf(row.get("state")), String.valueOf(row.get("row_version")));
	}

	/** "group note-or-dash actor-or-dash stateBefore" of the listing's archive row. */
	private String archiveRow(String listingId) {
		return jdbc.queryForObject("SELECT reason_group || ' ' || coalesce(note, '-') || ' ' || coalesce(archived_by, '-')"
				+ " || ' ' || state_before FROM listing_archives WHERE listing_id = ?", String.class, listingId);
	}

	private List<String> revisionStatuses(String listingId) {
		return jdbc.queryForList("SELECT revision_no || ' ' || status FROM listing_revisions WHERE listing_id = ?"
				+ " ORDER BY revision_no", String.class, listingId);
	}

	/** "action revision-or-dash actor" of the listing's history rows, by action. */
	private List<String> historyAfterResume(String listingId) {
		return jdbc.queryForList("SELECT action || ' ' || coalesce(revision_no::text, '-') || ' ' || actor_user_id"
				+ " FROM listing_history WHERE listing_id = ? ORDER BY action", String.class, listingId);
	}

	private static List<Integer> numbers(Listing listing) {
		return listing.revisions().stream().map(ListingRevision::revisionNo).toList();
	}

	private static List<String> rowIds(List<ListingRow> rows) {
		return rows.stream().map(ListingRow::listingId).toList();
	}

	private static List<String> entries(List<TakedownEntry> entries) {
		return entries.stream().map(entry -> entry.takedown().id() + " " + (entry.reinstated() ? "reinstated" : "open")
				+ " " + (entry.markHandled() ? "handled" : "unhandled")).toList();
	}

	private int count(String sql, Object... arguments) {
		return jdbc.queryForObject(sql, Integer.class, arguments);
	}

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}
}
