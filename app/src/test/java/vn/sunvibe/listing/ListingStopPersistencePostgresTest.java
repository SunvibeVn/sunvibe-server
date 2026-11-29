package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.PauseReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.PauseRecord;
import vn.sunvibe.listing.core.domain.model.listing.StopNote;
import vn.sunvibe.listing.core.domain.model.listing.TakedownReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.TakedownRecord;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.OpenStops;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The stop records' persistence on a real PostgreSQL (listing-publish E06-S8 spec E06S8-D4, D5, ST-25; plan E06S8-P2): the
 * open records read back in one statement with their times to the microsecond; a pause and its resume written inside the
 * listing's guarded write with the publication row; a close of a record already closed, and an insert beside an open
 * record, answered as a concurrent change with the whole write rolled back. The annotations are those of
 * {@link ListingPublicationPersistencePostgresTest}, so this class shares its context; its rows are seeded by SQL first
 * (testing.md), times from the JVM clock. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingStopPersistencePostgresTest {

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
			jdbc.update("DELETE FROM listing_revision_fees WHERE revision_id IN"
					+ " (SELECT id FROM listing_revisions WHERE listing_id = ?)", id);
			jdbc.update("DELETE FROM listing_history WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listings WHERE id = ?", id);
		}
		created.clear();
	}

	/** ST-25: the open pause and takedown only, every field, their times the microsecond-truncated instants written. */
	@Test
	void findOpenStops_openOnly_timesMicroseconds() {
		String listingId = insertListingRow("URGENTLY_UNPUBLISHED");
		Instant closedAt = now().minusSeconds(120);
		Instant pausedAt = now().minusSeconds(60);
		Instant takenDownAt = now();
		String sale = ids.generateId();
		String reviewer = ids.generateId();
		insertPause(ids.generateId(), listingId, "OTHER", "Lần trước", sale, closedAt.minusSeconds(60), sale, closedAt);
		String pauseId = ids.generateId();
		insertPause(pauseId, listingId, "CONTENT_EDIT", "Đang sửa ảnh", sale, pausedAt, null, null);
		String takedownId = ids.generateId();
		insertTakedown(takedownId, listingId, "SUSPECTED_FRAUD", "Nghi gian lận", reviewer, takenDownAt, "PAUSED");
		String other = insertListingRow("PUBLISHED");

		OpenStops stops = tx(() -> listings.findOpenStops(listingId));

		assertAll(
				() -> assertEquals(PauseRecord.opened(pauseId, listingId, PauseReasonGroup.CONTENT_EDIT,
						StopNote.of("Đang sửa ảnh"), sale, pausedAt), stops.pauseOrNull()),
				() -> assertEquals(TakedownRecord.opened(takedownId, listingId, TakedownReasonGroup.SUSPECTED_FRAUD,
						StopNote.of("Nghi gian lận"), reviewer, takenDownAt, ListingState.PAUSED),
						stops.takedownOrNull()),
				() -> assertEquals(OpenStops.NONE, tx(() -> listings.findOpenStops(other))));
	}

	/** E06S8-D4, D5: the pause row with the listing's state and version and no publication row; the resume closes it. */
	@Test
	void update_pauseThenResume_rowsWrittenWithTheListing() {
		String listingId = insertListingRow("PUBLISHED");
		insertLive(listingId, 1);
		String sale = ids.generateId();
		String manager = ids.generateId();
		String pauseId = ids.generateId();
		Instant pausedAt = now();

		tx(() -> {
			Listing listing = listings.findForPutLive(listingId, null).orElseThrow();
			listing.pause(PauseReasonGroup.OWNER_DEFERRAL, StopNote.of("Chủ nhà xin hoãn"), pauseId, ids.generateId(),
					sale, pausedAt);
			listings.update(listing);
			return null;
		});

		assertEquals(List.of("PAUSED", "1"), listingRow(listingId));
		assertEquals(pauseId + " OWNER_DEFERRAL Chủ nhà xin hoãn " + sale + " - -", pauseRow(pauseId));
		assertEquals(pausedAt, instant("SELECT paused_at FROM listing_pauses WHERE id = ?", pauseId));
		assertEquals(0, publicationRows(listingId));

		Instant resumedAt = now();
		tx(() -> {
			OpenStops stops = listings.findOpenStops(listingId);
			Listing listing = listings.findForPutLive(listingId, null).orElseThrow();
			listing.resume(stops.pauseOrNull(), ids.generateId(), manager, resumedAt);
			listings.update(listing);
			return null;
		});

		assertEquals(List.of("PUBLISHED", "2"), listingRow(listingId));
		assertEquals(pauseId + " OWNER_DEFERRAL Chủ nhà xin hoãn " + sale + " " + manager + " set", pauseRow(pauseId));
		assertEquals(resumedAt, instant("SELECT resumed_at FROM listing_pauses WHERE id = ?", pauseId));
		assertEquals(1, publicationRows(listingId));
		assertEquals(OpenStops.NONE, tx(() -> listings.findOpenStops(listingId)));
	}

	/** E06S8-D4: closing a record a concurrent write closed answers a concurrent change; the listing row rolls back. */
	@Test
	void update_closeClosedRecord_listingChangedRolledBack() {
		String paused = insertListingRow("PAUSED");
		insertLive(paused, 1);
		String pauseId = ids.generateId();
		insertPause(pauseId, paused, "OTHER", "Tạm dừng", ids.generateId(), now().minusSeconds(60), null, null);
		OpenStops pauseStops = tx(() -> listings.findOpenStops(paused));
		jdbc.update("UPDATE listing_pauses SET resumed_by = ?, resumed_at = ? WHERE id = ?", ids.generateId(),
				Timestamp.from(now()), pauseId);

		assertThrows(ListingChangedException.class, () -> tx(() -> {
			Listing listing = listings.findForPutLive(paused, null).orElseThrow();
			listing.resume(pauseStops.pauseOrNull(), ids.generateId(), ids.generateId(), now());
			listings.update(listing);
			return null;
		}));

		String takenDown = insertListingRow("URGENTLY_UNPUBLISHED");
		insertDraft(takenDown, 1);
		String takedownId = ids.generateId();
		insertTakedown(takedownId, takenDown, "COMPLAINT", "Khiếu nại", ids.generateId(), now().minusSeconds(60),
				"UNPUBLISHED");
		OpenStops takedownStops = tx(() -> listings.findOpenStops(takenDown));
		jdbc.update("UPDATE listing_takedowns SET reinstated_by = ?, reinstated_at = ?, reinstatement_note = 'Đã xong'"
				+ " WHERE id = ?", ids.generateId(), Timestamp.from(now()), takedownId);

		assertThrows(ListingChangedException.class, () -> tx(() -> {
			Listing listing = listings.findForPutLive(takenDown, null).orElseThrow();
			listing.reinstate(takedownStops.takedownOrNull(), StopNote.of("Đưa lại"), ids.generateId(), ids.generateId(),
					now());
			listings.update(listing);
			return null;
		}));

		assertEquals(List.of("PAUSED", "0"), listingRow(paused));
		assertEquals(List.of("URGENTLY_UNPUBLISHED", "0"), listingRow(takenDown));
	}

	/** E06S8-D4: an insert the open-record index refuses is a concurrent change, never a data integrity failure. */
	@Test
	void update_insertBesideOpenRecord_listingChangedNotIntegrity() {
		String published = insertListingRow("PUBLISHED");
		insertLive(published, 1);
		insertPause(ids.generateId(), published, "OTHER", "Đã có", ids.generateId(), now().minusSeconds(60), null, null);
		String unpublished = insertListingRow("UNPUBLISHED");
		insertDraft(unpublished, 1);
		insertTakedown(ids.generateId(), unpublished, "COMPLAINT", "Đã có", ids.generateId(), now().minusSeconds(60),
				"UNPUBLISHED");

		assertThrows(ListingChangedException.class, () -> tx(() -> {
			Listing listing = listings.findForPutLive(published, null).orElseThrow();
			listing.pause(PauseReasonGroup.CONTENT_EDIT, StopNote.of("Lần hai"), ids.generateId(), ids.generateId(),
					ids.generateId(), now());
			listings.update(listing);
			return null;
		}));
		assertThrows(ListingChangedException.class, () -> tx(() -> {
			Listing listing = listings.findForPutLive(unpublished, null).orElseThrow();
			listing.takeDown(TakedownReasonGroup.SUSPECTED_FRAUD, StopNote.of("Lần hai"), ids.generateId(),
					ids.generateId(), ids.generateId(), now());
			listings.update(listing);
			return null;
		}));

		assertEquals(List.of("PUBLISHED", "0"), listingRow(published));
		assertEquals(List.of("UNPUBLISHED", "0"), listingRow(unpublished));
		assertEquals(1, count("SELECT count(*) FROM listing_pauses WHERE listing_id = ?", published));
		assertEquals(1, count("SELECT count(*) FROM listing_takedowns WHERE listing_id = ?", unpublished));
	}

	private void insertPause(String id, String listingId, String group, String note, String by, Instant at,
	                         String resumedBy, Instant resumedAt) {
		jdbc.update("INSERT INTO listing_pauses (id, listing_id, reason_group, note, paused_by, paused_at, resumed_by,"
				+ " resumed_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", id, listingId, group, note, by, Timestamp.from(at),
				resumedBy, resumedAt == null ? null : Timestamp.from(resumedAt));
	}

	private void insertTakedown(String id, String listingId, String group, String note, String by, Instant at,
	                            String stateBefore) {
		jdbc.update("INSERT INTO listing_takedowns (id, listing_id, reason_group, note, taken_down_by, taken_down_at,"
				+ " state_before) VALUES (?, ?, ?, ?, ?, ?, ?)", id, listingId, group, note, by, Timestamp.from(at),
				stateBefore);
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
	private String insertListingRow(String state) {
		String id = ids.generateId();
		created.add(id);
		Timestamp at = Timestamp.from(now());
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
						+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, ?, ?, ?, ?)",
				id, ListingCode.draw(RANDOM).value(), ids.generateId(), ids.generateId(), state, ids.generateId(), at, at);
		return id;
	}

	private List<String> listingRow(String listingId) {
		Map<String, Object> row = jdbc.queryForMap("SELECT state, row_version FROM listings WHERE id = ?", listingId);
		return List.of(String.valueOf(row.get("state")), String.valueOf(row.get("row_version")));
	}

	/** "id group note by resumedBy-or-dash resumedAt-set-or-dash" of one pause row. */
	private String pauseRow(String pauseId) {
		return jdbc.queryForObject("SELECT id || ' ' || reason_group || ' ' || note || ' ' || paused_by || ' '"
				+ " || coalesce(resumed_by, '-') || ' ' || CASE WHEN resumed_at IS NULL THEN '-' ELSE 'set' END"
				+ " FROM listing_pauses WHERE id = ?", String.class, pauseId);
	}

	private Instant instant(String sql, String id) {
		return jdbc.queryForObject(sql, Timestamp.class, id).toInstant();
	}

	private int publicationRows(String listingId) {
		return count("SELECT count(*) FROM listing_publications WHERE listing_id = ?", listingId);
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
