package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
import vn.sunvibe.listing.core.domain.repository.ListingPhotoReadCountDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The hourly count of opened listing photos on a real PostgreSQL (listing-publish E06-S13 spec 3.8, 5.4): the limit holds
 * inside one statement, also for two reads at once. The order of the race is forced by a count that stays open while the
 * other is seen waiting for it. The annotations are those of {@link ListingPhotoJobPostgresTest}, so this class shares its
 * context; the times come from the JVM clock. Needs Docker; a Linux run is the evidence of a race test.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingPhotoReadCountPostgresTest {

	private static final String FULL = "FULL";
	private static final String PREVIEW = "PREVIEW";

	private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
	private final Instant hour = now.truncatedTo(ChronoUnit.HOURS);

	@Autowired
	private ListingPhotoReadCountDomainRepository readCounts;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private IdGenerator<String> ids;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private String user;

	@BeforeEach
	void newUser() {
		user = ids.generateId();
	}

	@AfterEach
	void deleteRows() {
		jdbc.update("DELETE FROM listing_photo_read_counts");
	}

	/** A refused read is not counted, and another kind, hour or user has a count of its own. */
	@Test
	void count_upToTheLimit_thenRefused() {
		assertEquals(List.of(true, true, true, false, false), List.of(count(user, FULL, hour, 3), count(user, FULL, hour, 3),
				count(user, FULL, hour, 3), count(user, FULL, hour, 3), count(user, FULL, hour, 3)));

		assertEquals(3, reads(FULL, hour));
		assertTrue(count(user, PREVIEW, hour, 3), "another kind");
		assertTrue(count(user, FULL, hour.plus(1, ChronoUnit.HOURS), 3), "the next hour");
		assertTrue(count(ids.generateId(), FULL, hour, 3), "another user");
		assertEquals(3, reads(FULL, hour));
	}

	/** One place is left: the second read waits for the row the first one holds, and then finds the limit reached. */
	@Test
	void count_twoAtOnce_neverOverTheLimit() {
		assertTrue(count(user, FULL, hour, 2));
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<Boolean> second = tx(() -> {
				assertTrue(readCounts.count(user, FULL, hour, 2), "the last place");
				Future<Boolean> waiting = executor.submit(() -> count(user, FULL, hour, 2));
				awaitWaiter(waiting);
				return waiting;
			});

			assertFalse(await(second), "both took the last place");
		}
		assertEquals(2, reads(FULL, hour));
	}

	@Test
	void markRefused_firstOfTheHour_onlyOnce() {
		assertTrue(count(user, FULL, hour, 1));
		assertTrue(count(user, PREVIEW, hour, 1));

		assertTrue(tx(() -> readCounts.markRefused(user, FULL, hour, now)));
		assertFalse(tx(() -> readCounts.markRefused(user, FULL, hour, now.plusSeconds(1))));

		assertEquals(Timestamp.from(now), refusedAt(FULL), "the time of the first");
		assertTrue(tx(() -> readCounts.markRefused(user, PREVIEW, hour, now)), "another kind has its own first");
	}

	@Test
	void purgeBefore_olderHours_gone() {
		Instant twoHoursAgo = hour.minus(2, ChronoUnit.HOURS);
		for (Instant at : List.of(hour.minus(4, ChronoUnit.HOURS), hour.minus(3, ChronoUnit.HOURS), twoHoursAgo, hour)) {
			assertTrue(count(user, FULL, at, 5));
		}

		assertEquals(2, tx(() -> readCounts.purgeBefore(twoHoursAgo)));

		assertEquals(List.of(Timestamp.from(twoHoursAgo), Timestamp.from(hour)), jdbc.queryForList(
				"SELECT hour_start FROM listing_photo_read_counts ORDER BY hour_start", Timestamp.class));
	}

	private boolean count(String userId, String kind, Instant hourStart, int limit) {
		return tx(() -> readCounts.count(userId, kind, hourStart, limit));
	}

	private int reads(String kind, Instant hourStart) {
		return jdbc.queryForObject("SELECT reads FROM listing_photo_read_counts WHERE user_id = ? AND kind = ?"
				+ " AND hour_start = ?", Integer.class, user, kind, Timestamp.from(hourStart));
	}

	private Timestamp refusedAt(String kind) {
		return jdbc.queryForObject("SELECT refused_at FROM listing_photo_read_counts WHERE user_id = ? AND kind = ?",
				Timestamp.class, user, kind);
	}

	/** Until the live lock table shows another transaction waiting for the one this thread has open. */
	private void awaitWaiter(Future<?> blocked) {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
		while (jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'transactionid' AND NOT granted"
				+ " AND transactionid = pg_current_xact_id()::xid", Integer.class) == 0) {
			assertFalse(blocked.isDone(), "the other read did not wait");
			assertTrue(System.nanoTime() < deadline, "nobody waits for the row");
			pause();
		}
	}

	private static <T> T await(Future<T> work) {
		try {
			return work.get(20, TimeUnit.SECONDS);
		} catch (Exception e) {
			throw new AssertionError("the other read did not end", e);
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

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}
}
