package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.DisplayConditions;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessChannel;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessOutcome;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessRecord;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.PublicFingerprint;
import vn.sunvibe.listing.core.domain.model.listing.PutLiveMoment;
import vn.sunvibe.listing.core.domain.model.listing.StopNote;
import vn.sunvibe.listing.core.domain.model.listing.UnitAvailability;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.OpenStops;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The time of a publication's last public change on a real PostgreSQL (listing-detail E07-S4 spec E07S4-D7): each write
 * of the publication row, by a put live, a resume, a reinstatement or a confirmation that puts live, stores the time of
 * its command, and the mark of a newer confirmation or of the listing job moves it forward only. The annotations are those of {@link ListingPublicationPersistencePostgresTest}, so this class shares its
 * context; rows are seeded by SQL, times from the JVM clock (testing.md). Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingPublicChangedAtPersistencePostgresTest {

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
			jdbc.update("DELETE FROM listing_freshness_records WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listing_revision_fees WHERE revision_id IN"
					+ " (SELECT id FROM listing_revisions WHERE listing_id = ?)", id);
			jdbc.update("DELETE FROM listing_history WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listings WHERE id = ?", id);
		}
		created.clear();
	}

	@Test
	void update_putLive_publicChangedAtIsTheCommandsTime() {
		String listingId = insertListingRow("UNPUBLISHED");
		insertRevision(listingId, 1, "APPROVED", null);
		Instant now = now();

		putLive(listingId, 1, now);

		assertAll(
				() -> assertEquals(now, publicChangedAt(listingId)),
				() -> assertEquals(now, wentLiveAt(listingId)));
	}

	/** The public data is shown again from the resume on; the revision's own put-live time stays. */
	@Test
	void update_resume_publicChangedAtIsTheResumesTimeWentLiveKept() {
		Instant liveSince = now().minusSeconds(3_600);
		String listingId = insertListingRow("PAUSED");
		insertRevision(listingId, 1, "LIVE", liveSince);
		jdbc.update("INSERT INTO listing_pauses (id, listing_id, reason_group, note, paused_by, paused_at) VALUES"
				+ " (?, ?, 'OTHER', 'Tạm dừng', ?, ?)", ids.generateId(), listingId, ids.generateId(),
				Timestamp.from(now().minusSeconds(30)));
		Instant resumedAt = now();

		tx(() -> {
			OpenStops stops = listings.findOpenStops(listingId);
			Listing listing = listings.findForPutLive(listingId, null).orElseThrow();
			listing.resume(stops.pauseOrNull(), ids.generateId(), ids.generateId(), resumedAt);
			listings.update(listing);
			return null;
		});

		assertAll(
				() -> assertEquals(resumedAt, publicChangedAt(listingId)),
				() -> assertEquals(liveSince, wentLiveAt(listingId)));
	}

	/** An urgent takedown of a Published listing, then its reinstatement to Published. */
	@Test
	void update_reinstate_publicChangedAtIsTheReinstatementsTime() {
		Instant liveSince = now().minusSeconds(3_600);
		String listingId = insertListingRow("URGENTLY_UNPUBLISHED");
		insertRevision(listingId, 1, "LIVE", liveSince);
		jdbc.update("INSERT INTO listing_takedowns (id, listing_id, reason_group, note, taken_down_by, taken_down_at,"
				+ " state_before) VALUES (?, ?, 'COMPLAINT', 'Khiếu nại', ?, ?, 'PUBLISHED')", ids.generateId(), listingId,
				ids.generateId(), Timestamp.from(now().minusSeconds(60)));
		Instant reinstatedAt = now();

		tx(() -> {
			OpenStops stops = listings.findOpenStops(listingId);
			Listing listing = listings.findForPutLive(listingId, null).orElseThrow();
			listing.reinstate(stops.takedownOrNull(), StopNote.of("Đưa lại"), ids.generateId(), ids.generateId(),
					reinstatedAt);
			listings.update(listing);
			return null;
		});

		assertAll(
				() -> assertEquals("PUBLISHED", jdbc.queryForObject("SELECT state FROM listings WHERE id = ?", String.class,
						listingId)),
				() -> assertEquals(reinstatedAt, publicChangedAt(listingId)),
				() -> assertEquals(liveSince, wentLiveAt(listingId)));
	}

	@Test
	void recordFreshnessWithPutLive_publicChangedAtIsTheRecordsTime() {
		String listingId = insertListingRow("UNPUBLISHED");
		insertRevision(listingId, 1, "APPROVED", null);
		long version = rowVersion(listingId);
		Instant now = now();
		LocalDate today = FreshnessPolicy.today(now);
		String sale = ids.generateId();

		tx(() -> {
			Listing listing = listings.findForPutLive(listingId, null).orElseThrow();
			assertEquals(List.of(), listing.tryPutLive(1, holding(listing, 1, now), PutLiveMoment.VALID_CONFIRMATION, null,
					now, ids.generateId(), ids.generateId()));
			listings.recordFreshnessWithPutLive(listing, version, now, new FreshnessSummary(today, true),
					new FreshnessRecord(ids.generateId(), listingId, version + 1, today, now, sale, FreshnessChannel.CALL,
							FreshnessOutcome.AVAILABLE, true, true, null),
					new ListingHistoryEntry(ids.generateId(), ListingHistoryAction.FRESHNESS_RECORDED, null, sale, now));
			return null;
		});

		assertEquals(now, publicChangedAt(listingId));
	}

	/** A later time moves the column, an equal or an earlier one does not; an empty column counts as the put-live time. */
	@Test
	void markPublicChanged_forwardOnly() {
		Instant liveAt = now();
		String listingId = publishedAt(liveAt);
		List<Instant> stored = new ArrayList<>();

		for (Instant at : List.of(liveAt.plusSeconds(60), liveAt.plusSeconds(60), liveAt.plusSeconds(59))) {
			mark(listingId, at);
			stored.add(publicChangedAt(listingId));
		}
		jdbc.update("UPDATE listing_publications SET public_changed_at = NULL WHERE listing_id = ?", listingId);
		for (Instant at : List.of(liveAt.minusSeconds(1), liveAt, liveAt.plus(1, ChronoUnit.MICROS))) {
			mark(listingId, at);
			stored.add(publicChangedAt(listingId));
		}

		assertEquals(Arrays.asList(liveAt.plusSeconds(60), liveAt.plusSeconds(60), liveAt.plusSeconds(60), null, null,
				liveAt.plus(1, ChronoUnit.MICROS)), stored);
	}

	/** A listing that is not shown by any row has nothing to mark, and no other listing's row is touched. */
	@Test
	void markPublicChanged_noPublicationRow_nothingWritten() {
		Instant liveAt = now();
		String other = publishedAt(liveAt);
		String unpublished = insertListingRow("UNPUBLISHED");

		mark(unpublished, liveAt.plusSeconds(60));

		assertAll(
				() -> assertEquals(0, count("SELECT count(*) FROM listing_publications WHERE listing_id = ?", unpublished)),
				() -> assertEquals(liveAt, publicChangedAt(other)));
	}

	/** The mark decides nothing: no version moves and no other column of the publication or of the listing changes. */
	@Test
	void markPublicChanged_rowVersionAndOtherColumnsKept() {
		Instant liveAt = now();
		String listingId = publishedAt(liveAt);
		String publicationBefore = otherColumns(listingId);
		String listingBefore = listingRow(listingId);

		mark(listingId, liveAt.plusSeconds(60));

		assertAll(
				() -> assertEquals(liveAt.plusSeconds(60), publicChangedAt(listingId)),
				() -> assertEquals(publicationBefore, otherColumns(listingId)),
				() -> assertEquals(listingBefore, listingRow(listingId)));
	}

	/**
	 * The listing job and an archive of the same listing, each holding first: both take the publication row, then the
	 * fingerprint, so the one that waits goes on after the other's commit and neither ends in a deadlock.
	 */
	@Test
	void jobMarkAndArchive_eitherOrder_noDeadlock() throws Exception {
		Instant at = now().plusSeconds(60);
		PublicFingerprint read = new PublicFingerprint(false, 1);
		PublicFingerprint next = new PublicFingerprint(true, 1);
		String jobFirst = publishedAt(now());
		insertFingerprint(jobFirst, read);
		String archiveFirst = publishedAt(now());
		insertFingerprint(archiveFirst, read);

		boolean jobFirstWrote = race(
				held -> {
					listings.markPublicChanged(jobFirst, at);
					held.run();
					return listings.saveFingerprint(jobFirst, read, next, at);
				},
				() -> archive(jobFirst));
		boolean archiveFirstWrote = race(
				held -> {
					archive(archiveFirst);
					held.run();
					return false;
				},
				() -> {
					listings.markPublicChanged(archiveFirst, at);
					return listings.saveFingerprint(archiveFirst, read, next, at);
				});

		assertAll(
				() -> assertEquals(List.of(true, false), List.of(jobFirstWrote, archiveFirstWrote),
						"the job writes its fingerprint before the archive, and none after it"),
				() -> assertEquals(List.of("ARCHIVED", "ARCHIVED"), List.of(state(jobFirst), state(archiveFirst))),
				() -> assertEquals(List.of(0, 0), List.of(publicRows(jobFirst), publicRows(archiveFirst)),
						"no publication and no fingerprint row is left"));
	}

	/**
	 * Runs two sides in READ COMMITTED transactions of their own: the holder calls the runnable it is given after its first
	 * write and is held there until this database shows the other side waiting for a lock. Both must end without an error.
	 *
	 * @return whether the job's side wrote its fingerprint: true when either side answers true
	 */
	private boolean race(Function<Runnable, Boolean> holder, Supplier<Boolean> waiter) throws Exception {
		CountDownLatch holding = new CountDownLatch(1);
		CountDownLatch goOn = new CountDownLatch(1);
		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			try {
				Future<Boolean> first = executor.submit(() -> readCommitted(() -> holder.apply(() -> {
					holding.countDown();
					await(goOn);
				})));
				await(holding);
				Future<Boolean> second = executor.submit(() -> readCommitted(waiter));
				awaitAWaiter();
				goOn.countDown();
				boolean firstWrote = first.get(60, TimeUnit.SECONDS);
				return second.get(60, TimeUnit.SECONDS) || firstWrote;
			} finally {
				goOn.countDown();
			}
		}
	}

	/** Polls until one session of this database waits for a lock, for at most 30 s; the poll decides no order. */
	private void awaitAWaiter() throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
		while (System.nanoTime() < deadline) {
			// a wait for a row is a wait for a transaction id, whose database is null in pg_locks: joined by session
			if (count("SELECT count(*) FROM pg_locks l JOIN pg_stat_activity a ON a.pid = l.pid WHERE NOT l.granted"
					+ " AND a.datname = current_database()") >= 1) {
				return;
			}
			Thread.sleep(20);
		}
		throw new AssertionError("no side ever waited on a lock");
	}

	private static void await(CountDownLatch latch) {
		try {
			if (!latch.await(60, TimeUnit.SECONDS)) {
				throw new AssertionError("the other side never came");
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(e);
		}
	}

	/** The listing archived through the repository in the caller's transaction; answers false, as it writes no fingerprint. */
	private boolean archive(String listingId) {
		Listing listing = listings.findForArchive(listingId).orElseThrow();
		listing.archive(ArchiveReasonGroup.UNIT_LET, StopNote.of("Căn đã cho thuê"), ids.generateId(), ids::generateId,
				now());
		listings.update(listing);
		return false;
	}

	private void insertFingerprint(String listingId, PublicFingerprint fingerprint) {
		jdbc.update("INSERT INTO listing_public_fingerprints (listing_id, visible, listing_row_version, evaluated_at)"
				+ " VALUES (?, ?, ?, ?)", listingId, fingerprint.visible(), fingerprint.listingRowVersion(),
				Timestamp.from(now()));
	}

	/** How many publication and fingerprint rows the listing has. */
	private int publicRows(String listingId) {
		return count("SELECT count(*) FROM listing_publications WHERE listing_id = ?", listingId)
				+ count("SELECT count(*) FROM listing_public_fingerprints WHERE listing_id = ?", listingId);
	}

	private void mark(String listingId, Instant at) {
		tx(() -> {
			listings.markPublicChanged(listingId, at);
			return null;
		});
	}

	/** A Published listing whose publication row a put live at the time given wrote. */
	private String publishedAt(Instant liveAt) {
		String listingId = insertListingRow("UNPUBLISHED");
		insertRevision(listingId, 1, "APPROVED", null);
		putLive(listingId, 1, liveAt);
		return listingId;
	}

	/** The listing's publication row without the time under test, as one text. */
	private String otherColumns(String listingId) {
		return jdbc.queryForObject("SELECT (to_jsonb(p) - 'public_changed_at')::text FROM listing_publications p"
				+ " WHERE p.listing_id = ?", String.class, listingId);
	}

	private String listingRow(String listingId) {
		return jdbc.queryForObject("SELECT to_jsonb(l)::text FROM listings l WHERE l.id = ?", String.class, listingId);
	}

	private String state(String listingId) {
		return jdbc.queryForObject("SELECT state FROM listings WHERE id = ?", String.class, listingId);
	}

	private int count(String sql, Object... arguments) {
		return jdbc.queryForObject(sql, Integer.class, arguments);
	}

	private void putLive(String listingId, int revisionNo, Instant now) {
		tx(() -> {
			Listing listing = listings.findForPutLive(listingId, revisionNo).orElseThrow();
			assertEquals(List.of(), listing.tryPutLive(revisionNo, holding(listing, revisionNo, now),
					PutLiveMoment.SALE_COMMAND, ids.generateId(), now, ids.generateId(), ids.generateId()));
			listings.update(listing);
			return null;
		});
	}

	/** Every display condition holding for the revision: its own terms in effect, available, confirmed today. */
	private static DisplayConditions holding(Listing listing, int revisionNo, Instant now) {
		return new DisplayConditions(ListingState.UNPUBLISHED, false, true, List.of(),
				listing.revision(revisionNo).orElseThrow().termsOrNull(), UnitAvailability.AVAILABLE, false,
				new FreshnessSummary(FreshnessPolicy.today(now), true));
	}

	/** A revision with every column a put live needs, in the status given; a Live one went live at the time given. */
	private void insertRevision(String listingId, int number, String status, Instant wentLiveAtOrNull) {
		Timestamp at = Timestamp.from(now());
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at,"
				+ " updated_at, title, description, terms_source, terms_captured_at, terms_monthly_rent,"
				+ " terms_deposit_basis, terms_deposit_months, terms_minimum_term_months, terms_payment_period_months,"
				+ " unit_asset_type, unit_province_code, unit_province_name, unit_ward_code, unit_ward_name, unit_bedrooms,"
				+ " unit_bathrooms, unit_area_sqm, submitted_at, submitted_by, fee_names_checked, went_live_at) VALUES (?,"
				+ " ?, ?, ?, ?, ?, ?, ?, ?, 'IN_EFFECT', ?, 8000000, 'MONTHS', 2, 6, 1, 'APARTMENT', '48', 'Đà Nẵng',"
				+ " '20194', 'Phường Hải Châu', 2, 1, 32.5, ?, ?, true, ?)", ids.generateId(), listingId, number, status,
				ids.generateId(), at, at, TITLE, "Mô tả ".repeat(30), at, at, ids.generateId(),
				wentLiveAtOrNull == null ? null : Timestamp.from(wentLiveAtOrNull));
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

	private Instant publicChangedAt(String listingId) {
		return publicationTime(listingId, "public_changed_at");
	}

	private Instant wentLiveAt(String listingId) {
		return publicationTime(listingId, "went_live_at");
	}

	/** A time of the listing's publication row, or null when the column is empty. */
	private Instant publicationTime(String listingId, String column) {
		Timestamp value = jdbc.queryForObject("SELECT " + column + " FROM listing_publications WHERE listing_id = ?",
				Timestamp.class, listingId);
		return value == null ? null : value.toInstant();
	}

	private long rowVersion(String listingId) {
		return jdbc.queryForObject("SELECT row_version FROM listings WHERE id = ?", Long.class, listingId);
	}

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}

	/** The work in a READ COMMITTED transaction of its own, as the listing job runs a chunk. */
	private <T> T readCommitted(Supplier<T> work) {
		TransactionTemplate template = new TransactionTemplate(transactionManager);
		template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
		return template.execute(status -> work.get());
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}
}
