package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.PhotoJobErrorCode;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoJobDomainRepository;
import vn.sunvibe.listing.core.domain.repository.PhotoJobClaim;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.listing.core.infrastructure.persistence.support.ListingPhotoJobSql;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The job row of a photo on a real PostgreSQL (listing-publish E06-S12 spec 5.3, 5.4): the fair claim, its lease, the
 * guarded updates only the current token passes, and the sweep's close. The orders of the races are forced by locks a
 * test holds and sees waited for. The annotations are those of {@link ListingPhotoPersistencePostgresTest}, so this class
 * shares its context; times come from the JVM clock. Needs Docker; a Linux run is the evidence of a race test.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingPhotoJobPostgresTest {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final Duration ONE_MICRO = Duration.of(1, ChronoUnit.MICROS);
	private static final Duration LEASE = Duration.ofMinutes(5);
	private static final String FIRST = "01JPH0T0J0BF1RST0000000001";
	private static final String SECOND = "01JPH0T0J0BSEC0ND000000001";
	/** The lock the claim waits for inside its read of the uploaders' last runs. */
	private static final long GATE = 6_012L;
	private static final String FAIRNESS_READ = "FROM listing_photo_jobs s";

	@Autowired
	private ListingPhotoJobDomainRepository jobs;

	@Autowired
	private ListingPhotoDomainRepository photos;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private NamedParameterJdbcTemplate namedJdbc;

	@Autowired
	private DataSource dataSource;

	@Autowired
	private IdGenerator<String> ids;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
	private String listing;

	@BeforeEach
	void onlyOwnJobs() {
		jdbc.update("DELETE FROM listing_photo_jobs");
		listing = insertListing();
	}

	@AfterEach
	void deleteRows() {
		jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", listing);
		jdbc.update("DELETE FROM listings WHERE id = ?", listing);
	}

	/** A job is claimable from its due time on, and the row says who runs it, since when and until when. */
	@Test
	void claimNext_dueJob_tokenAttemptRunTimeAndLeaseWritten() {
		String uploader = ids.generateId();
		String photo = enqueued(uploader, now);
		assertEquals(new JobRow(uploader, "PENDING", 0, 0, now, null, null, null, now, null), row(photo));

		assertEquals(Optional.of(new PhotoJobClaim(photo, uploader, FIRST, 1, 0)), claimNext(now, FIRST));

		assertEquals(new JobRow(uploader, "PENDING", 1, 0, now.plus(LEASE), FIRST, now, null, now, null), row(photo));
	}

	@Test
	void existsDue_pendingDoneAndFutureJobs_onlyDuePending() {
		assertFalse(existsDue(now), "no job");
		String done = enqueued(ids.generateId(), now.minusSeconds(60));
		jdbc.update("UPDATE listing_photo_jobs SET state = 'DONE', finished_at = ? WHERE photo_id = ?",
				Timestamp.from(now), done);
		assertFalse(existsDue(now), "a finished job");
		enqueued(ids.generateId(), now.plus(ONE_MICRO));
		assertFalse(existsDue(now), "a job due later");

		assertTrue(existsDue(now.plus(ONE_MICRO)), "the same job at its due time");
	}

	/** Two instances: a claim that has not committed yet holds its job, and the other claim goes on to the next one. */
	@Test
	void claimNext_firstClaimStillOpen_secondTakesAnotherJob() {
		String longestDue = enqueued(ids.generateId(), now.minusSeconds(2));
		String next = enqueued(ids.generateId(), now.minusSeconds(1));
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			tx(() -> {
				assertEquals(longestDue, jobs.claimNext(now, FIRST, now.plus(LEASE)).orElseThrow().photoId());

				Future<Optional<PhotoJobClaim>> second = executor.submit(() -> claimNext(now, SECOND));

				assertEquals(Optional.of(next), await(second).map(PhotoJobClaim::photoId));
				return null;
			});
		}
	}

	/**
	 * SV-093: a claim that chose its job before another claim of the same job committed must not take it a second time.
	 * The statement is the adapter's own text; only its read of the uploaders' last runs goes through a function that
	 * waits, so it stops after its snapshot and before it locks a row.
	 */
	@Test
	void claimNext_jobTakenWhileReading_notTakenTwice() throws Exception {
		assertEquals(2, ListingPhotoJobSql.CLAIM_NEXT.split(Pattern.quote(FAIRNESS_READ), -1).length,
				"the claim reads the uploaders' last runs once");
		String photo = enqueued(ids.generateId(), now);
		jdbc.execute("CREATE SCHEMA claim_gate");
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			jdbc.execute("CREATE FUNCTION claim_gate.held_jobs() RETURNS SETOF public.listing_photo_jobs"
					+ " LANGUAGE plpgsql VOLATILE AS $$ BEGIN PERFORM pg_advisory_xact_lock_shared(" + GATE + ");"
					+ " RETURN QUERY SELECT * FROM public.listing_photo_jobs; END $$");
			Future<List<String>> parked;
			try (Connection gate = dataSource.getConnection()) {
				gate.setAutoCommit(false);
				try (Statement statement = gate.createStatement()) {
					statement.execute("SELECT pg_advisory_xact_lock(" + GATE + ")");
				}
				parked = executor.submit(this::claimBehindTheGate);
				awaitWaiter(parked, "SELECT count(*) FROM pg_locks l JOIN pg_database d ON d.oid = l.database"
						+ " WHERE d.datname = current_database() AND l.locktype = 'advisory' AND l.classid = 0"
						+ " AND l.objid = " + GATE + " AND NOT l.granted");

				assertEquals(photo, claimNext(now, FIRST).orElseThrow().photoId());
				gate.commit();
			}

			assertEquals(List.of(), await(parked), "the job was claimed twice");
			assertEquals(1, row(photo).attempts());
			assertEquals(FIRST, row(photo).leaseToken());
		} finally {
			jdbc.execute("DROP SCHEMA claim_gate CASCADE");
		}
	}

	/** S12-AC-9: many photos of one Sale do not hold up another Sale's first one. */
	@Test
	void claimNext_fiftyJobsOfOneUploader_otherUploaderServedSecond() {
		String busy = ids.generateId();
		String other = ids.generateId();
		for (int number = 50; number > 0; number--) {
			enqueued(busy, now.minusSeconds(number));
		}
		enqueued(other, now);

		assertEquals(List.of(busy, other, busy), List.of(claimNext(now, FIRST).orElseThrow().uploadedBy(),
				claimNext(now.plusSeconds(1), FIRST).orElseThrow().uploadedBy(),
				claimNext(now.plusSeconds(2), FIRST).orElseThrow().uploadedBy()));
	}

	/** A run that died: its job is due again by itself when the lease is over, and not a moment before. */
	@Test
	void claimNext_leaseOver_claimedAgainWithNewToken() {
		String uploader = ids.generateId();
		String photo = enqueued(uploader, now);
		assertTrue(claimNext(now, FIRST).isPresent());
		Instant leaseEnd = now.plus(LEASE);

		assertEquals(Optional.empty(), claimNext(leaseEnd.minus(ONE_MICRO), SECOND));
		assertEquals(Optional.of(new PhotoJobClaim(photo, uploader, SECOND, 2, 0)), claimNext(leaseEnd, SECOND));

		assertEquals(SECOND, row(photo).leaseToken());
	}

	/** The fence: whoever lost the job to another run changes nothing any more. */
	@Test
	void renewRetryFinish_staleToken_nothingChanged() {
		String photo = enqueued(ids.generateId(), now);
		assertTrue(claimNext(now, FIRST).isPresent());
		Instant later = now.plus(LEASE);
		assertTrue(claimNext(later, SECOND).isPresent());
		JobRow ofSecond = row(photo);

		assertAll(
				() -> assertFalse(tx(() -> jobs.renew(photo, FIRST, later.plusSeconds(600), later)), "renew"),
				() -> assertFalse(tx(() -> jobs.retry(photo, FIRST, later, PhotoJobErrorCode.SCANNER_SILENT, 1, later)),
						"retry"),
				() -> assertFalse(tx(() -> jobs.finish(photo, FIRST, null, later)), "finish"));

		assertEquals(ofSecond, row(photo));
	}

	/** A lease that ran out is not taken up again: another run may already be about to claim the job. */
	@Test
	void renew_leaseOver_refused() {
		String photo = enqueued(ids.generateId(), now);
		assertTrue(claimNext(now, FIRST).isPresent());
		Instant renewedAt = now.plus(LEASE).minus(ONE_MICRO);
		Instant leaseEnd = renewedAt.plus(LEASE);

		assertTrue(tx(() -> jobs.renew(photo, FIRST, leaseEnd, renewedAt)));
		assertEquals(leaseEnd, row(photo).dueAt());
		assertFalse(tx(() -> jobs.renew(photo, FIRST, leaseEnd.plus(LEASE), leaseEnd)));

		assertEquals(leaseEnd, row(photo).dueAt());
	}

	@Test
	void retry_currentToken_dueCodeAndHitsWritten() {
		String uploader = ids.generateId();
		String photo = enqueued(uploader, now);
		assertTrue(claimNext(now, FIRST).isPresent());
		Instant dueAt = now.plusSeconds(30);

		assertTrue(tx(() -> jobs.retry(photo, FIRST, dueAt, PhotoJobErrorCode.SCAN_CONDITION, 1, now.plusSeconds(3))));

		assertEquals(new JobRow(uploader, "PENDING", 1, 1, dueAt, FIRST, now, "SCAN_CONDITION", now, null), row(photo));
		assertEquals(Optional.empty(), claimNext(dueAt.minus(ONE_MICRO), SECOND));
		assertEquals(Optional.of(new PhotoJobClaim(photo, uploader, SECOND, 2, 1)), claimNext(dueAt, SECOND));
	}

	/** Spec 5.5, "a run and the sweep": both take the job's row first, and the later one learns that it lost. */
	@Test
	void closeAgainstFinish_bothOrders_oneWins() {
		String closed = enqueued(ids.generateId(), now);
		assertEquals(closed, claimNext(now, FIRST).orElseThrow().photoId());
		String finished = enqueued(ids.generateId(), now);
		assertEquals(finished, claimNext(now, SECOND).orElseThrow().photoId());
		Instant end = now.plusSeconds(7);

		assertLaterLoses(() -> jobs.close(closed, PhotoJobErrorCode.SOURCE_EXPIRED, end),
				() -> jobs.finish(closed, FIRST, PhotoJobErrorCode.SOURCE_MISSING, end.plusSeconds(1)));
		assertLaterLoses(() -> jobs.finish(finished, SECOND, PhotoJobErrorCode.SOURCE_MISSING, end),
				() -> jobs.close(finished, PhotoJobErrorCode.SOURCE_EXPIRED, end.plusSeconds(1)));

		assertEnded(closed, "SOURCE_EXPIRED", end);
		assertEnded(finished, "SOURCE_MISSING", end);
	}

	/** Plan, review focus 4: processing that is switched on again does not take up what the sweep has ended. */
	@Test
	void claimNext_jobClosedBySweep_notTaken() {
		String photo = enqueued(ids.generateId(), now.minusSeconds(3_000));

		assertTrue(tx(() -> jobs.close(photo, PhotoJobErrorCode.SOURCE_EXPIRED, now)));

		assertEquals(now.minusSeconds(3_000), row(photo).dueAt());
		assertEquals(Optional.empty(), claimNext(now, FIRST));
		assertFalse(existsDue(now));
	}

	/** The first change is open in its transaction, the second waits for the row, and then changes nothing. */
	private void assertLaterLoses(Supplier<Boolean> first, Supplier<Boolean> second) {
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<Boolean> later = tx(() -> {
				assertTrue(first.get(), "the first one ends the job");
				Future<Boolean> waiting = executor.submit(() -> tx(second));
				awaitWaiter(waiting, "SELECT count(*) FROM pg_locks WHERE locktype = 'transactionid' AND NOT granted"
						+ " AND transactionid = pg_current_xact_id()::xid");
				return waiting;
			});
			assertFalse(await(later), "the later one ended the job too");
		}
	}

	private void assertEnded(String photo, String code, Instant finishedAt) {
		JobRow row = row(photo);
		assertAll(
				() -> assertEquals("DONE", row.state()),
				() -> assertEquals(code, row.lastCode()),
				() -> assertEquals(finishedAt, row.finishedAt()),
				() -> assertEquals(null, row.leaseToken()));
	}

	private List<String> claimBehindTheGate() {
		return tx(() -> namedJdbc.query(
				ListingPhotoJobSql.CLAIM_NEXT.replace(FAIRNESS_READ, "FROM claim_gate.held_jobs() s"),
				new MapSqlParameterSource("token", SECOND)
						.addValue("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
						.addValue("leaseUntil", OffsetDateTime.ofInstant(now.plus(LEASE), ZoneOffset.UTC)),
				(row, number) -> row.getString("photo_id")));
	}

	private Optional<PhotoJobClaim> claimNext(Instant at, String token) {
		return tx(() -> jobs.claimNext(at, token, at.plus(LEASE)));
	}

	private boolean existsDue(Instant at) {
		return tx(() -> jobs.existsDue(at));
	}

	/** Until the count of the statement, which reads the live lock table, sees the other transaction wait. */
	private void awaitWaiter(Future<?> blocked, String countOfWaiters) {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
		while (jdbc.queryForObject(countOfWaiters, Integer.class) == 0) {
			assertFalse(blocked.isDone(), "the other transaction did not wait");
			assertTrue(System.nanoTime() < deadline, "nobody waits for the lock");
			pause();
		}
	}

	private static <T> T await(Future<T> work) {
		try {
			return work.get(20, TimeUnit.SECONDS);
		} catch (Exception e) {
			throw new AssertionError("the other transaction did not end", e);
		}
	}

	private static void pause() {
		try {
			Thread.sleep(20);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new AssertionError(e);
		}
	}

	/** A new photo of this uploader with its job, due then. */
	private String enqueued(String uploader, Instant dueAt) {
		String photo = ids.generateId();
		tx(() -> {
			photos.insert(ListingPhoto.create(photo, listing, uploader, ids.generateId(), uploader,
							LocalDate.of(2026, 12, 20), SpaceLabel.KITCHEN, null, true, true, true, 5L, "a".repeat(64), now),
					RevisionPhotoEntry.added(listing, 1, photo, now));
			jobs.enqueue(photo, uploader, dueAt);
			return null;
		});
		return photo;
	}

	/** A listing with its revision 1, a Draft. */
	private String insertListing() {
		String id = ids.generateId();
		Timestamp at = Timestamp.from(now);
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
						+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, 'UNPUBLISHED', ?, ?, ?)",
				id, ListingCode.draw(RANDOM).value(), ids.generateId(), ids.generateId(), ids.generateId(), at, at);
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at, updated_at)"
				+ " VALUES (?, ?, 1, 'DRAFT', ?, ?, ?)", ids.generateId(), id, ids.generateId(), at, at);
		return id;
	}

	private JobRow row(String photo) {
		return jdbc.queryForObject("SELECT * FROM listing_photo_jobs WHERE photo_id = ?",
				(row, number) -> new JobRow(row.getString("uploaded_by"), row.getString("state"), row.getInt("attempts"),
						row.getInt("limit_hits"), time(row, "due_at"), row.getString("lease_token"),
						time(row, "last_run_at"), row.getString("last_code"), time(row, "created_at"),
						time(row, "finished_at")), photo);
	}

	private static Instant time(ResultSet row, String column) throws SQLException {
		Timestamp value = row.getTimestamp(column);
		return value == null ? null : value.toInstant();
	}

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}

	private record JobRow(String uploadedBy, String state, int attempts, int limitHits, Instant dueAt, String leaseToken,
			Instant lastRunAt, String lastCode, Instant createdAt, Instant finishedAt) {
	}
}
