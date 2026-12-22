package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason.NOT_STARTED;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason.SCANNER;
import static vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason.STORE;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.listing.core.domain.model.photo.PhotoIntakeHealth;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;
import vn.sunvibe.listing.core.domain.repository.PhotoIntakeHealthDomainRepository;

/**
 * The one health row of the photo intake on a real PostgreSQL (listing-publish E06-S13 spec 5.4, 5.5, S13-AC-14): a pause
 * keeps its first time, every failure counts, and only a clean sweep that saw every failure opens the intake. The
 * annotations are those of {@link ListingPhotoJobPostgresTest}, so this class shares its context; the times come from the
 * JVM clock. Needs Docker; a Linux run is the evidence of a race test.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingPhotoHealthPostgresTest {

	private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
	private final Instant seededAt = now.minusSeconds(3_600);

	@Autowired
	private PhotoIntakeHealthDomainRepository health;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	/** The row as its migration leaves it. */
	@BeforeEach
	@AfterEach
	void seedRow() {
		jdbc.update("UPDATE listing_media_health SET failure_seq = 0, last_failure_at = NULL, last_sweep_ok_at = NULL,"
				+ " last_probe_ok_at = NULL, last_worker_beat_at = NULL, intake_paused_since = ?,"
				+ " pause_reason = 'NOT_STARTED' WHERE id = 1", Timestamp.from(seededAt));
	}

	@Test
	void read_seededRow_pausedNotStarted() {
		PhotoIntakeHealth row = health.read();

		assertEquals(new PhotoIntakeHealth(0, null, null, null, null, seededAt, NOT_STARTED), row);
		assertFalse(row.accepts(now), "nothing is taken before the first clean sweep");
	}

	/** Each reason of the code is one the row can hold. */
	@Test
	void pause_twice_firstTimeKeptNewestReason() {
		open();
		Optional<PhotoPauseReason> before = Optional.empty();
		long failures = 0;
		for (PhotoPauseReason reason : PhotoPauseReason.values()) {
			Instant at = now.plusSeconds(failures);

			assertEquals(before, tx(() -> health.pause(reason, at)), reason.name());

			failures++;
			assertEquals(new PhotoIntakeHealth(failures, at, null, null, null, now, reason), health.read());
			before = Optional.of(reason);
		}
	}

	@Test
	void recordFailure_twice_sequenceCounts() {
		open();

		tx(() -> health.recordFailure(now));
		tx(() -> health.recordFailure(now.plusSeconds(1)));

		assertEquals(new PhotoIntakeHealth(2, now.plusSeconds(1), null, null, null, null, null), health.read());
	}

	@Test
	void recordProbePassedAndBeat_onlyTheirTimes() {
		tx(() -> health.recordProbePassed(now));
		tx(() -> health.recordBeat(now.plusSeconds(1)));

		assertEquals(new PhotoIntakeHealth(0, null, null, now, now.plusSeconds(1), seededAt, NOT_STARTED), health.read());
	}

	@Test
	void finishSweep_unchangedSequence_opens() {
		tx(() -> health.recordFailure(now));
		long atStart = health.read().failureSeq();

		assertTrue(tx(() -> health.finishSweep(atStart, true, now.plusSeconds(1))));

		assertEquals(new PhotoIntakeHealth(1, now, now.plusSeconds(1), null, null, null, null), health.read());
		assertTrue(health.read().accepts(now.plusSeconds(1)));
		assertFalse(tx(() -> health.finishSweep(atStart, true, now.plusSeconds(2))), "it was open already");
		assertEquals(now.plusSeconds(2), health.read().lastSweepOkAtOrNull());
	}

	/** Spec 5.5, "races": a sweep can never undo a failure it did not see. */
	@Test
	void finishSweep_failureBetweenReadAndCompletion_staysPausedSweepTimeWritten() {
		long atStart = health.read().failureSeq();
		tx(() -> health.pause(STORE, now));

		assertFalse(tx(() -> health.finishSweep(atStart, true, now.plusSeconds(1))));

		assertEquals(new PhotoIntakeHealth(1, now, now.plusSeconds(1), null, null, seededAt, STORE), health.read());
	}

	@Test
	void finishSweep_notClean_writesOnlyTheSweepTime() {
		assertFalse(tx(() -> health.finishSweep(0, false, now)));

		assertEquals(new PhotoIntakeHealth(0, null, now, null, null, seededAt, NOT_STARTED), health.read());
	}

	/** Two instances: the close of a sweep that waits for a pause sees it, although it began before that one committed. */
	@Test
	void finishSweep_pauseOfAnotherInstanceStillOpen_waitsAndStaysPaused() {
		long atStart = health.read().failureSeq();

		assertFalse(behind(() -> health.pause(STORE, now), () -> health.finishSweep(atStart, true, now.plusSeconds(1))));

		assertEquals(new PhotoIntakeHealth(1, now, now.plusSeconds(1), null, null, seededAt, STORE), health.read());
	}

	/** Two instances find the store down at once: one pause begins, and the later one knows that it goes on. */
	@Test
	void pause_pauseOfAnotherInstanceStillOpen_waitsAndGoesOn() {
		open();

		assertEquals(Optional.of(STORE),
				behind(() -> health.pause(STORE, now), () -> health.pause(SCANNER, now.plusSeconds(1))));

		assertEquals(new PhotoIntakeHealth(2, now.plusSeconds(1), null, null, null, now, SCANNER), health.read());
	}

	/** What the second write answers when the first one's transaction is open until the second is seen waiting for it. */
	private <T> T behind(Supplier<?> first, Supplier<T> second) {
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<T> later = tx(() -> {
				first.get();
				Future<T> waiting = executor.submit(() -> tx(second));
				awaitWaiter(waiting);
				return waiting;
			});
			return later.get(20, TimeUnit.SECONDS);
		} catch (InterruptedException | ExecutionException | TimeoutException e) {
			throw new AssertionError("the other transaction did not end", e);
		}
	}

	private void awaitWaiter(Future<?> blocked) {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
		while (jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'transactionid' AND NOT granted"
				+ " AND transactionid = pg_current_xact_id()::xid", Integer.class) == 0) {
			assertFalse(blocked.isDone(), "the other transaction did not wait");
			assertTrue(System.nanoTime() < deadline, "nobody waits for the row");
			Thread.onSpinWait();
		}
	}

	private void open() {
		jdbc.update("UPDATE listing_media_health SET intake_paused_since = NULL, pause_reason = NULL WHERE id = 1");
		assertNull(health.read().intakePausedSinceOrNull());
	}

	private void tx(Runnable work) {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.run());
	}

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}
}
