package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.springframework.jdbc.core.JdbcTemplate;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;

/** What the two tests of the listing commands' lock waits share (SV-472): the clock of a held lock, and the checks. */
final class ListingLockWaits implements AutoCloseable {

	/** What the commands that lock a listing take. */
	static final String LISTING = "select id from listings where id = ? for update";
	/** What every writer of an agreement takes; it stops a share lock. */
	static final String AGREEMENT = "select id from brokerage_agreements where id = ? for no key update";
	/** A command without a limit ends then, so that a red run shows how long it waited. */
	static final long LET_GO_MILLIS = 8_000;

	/** Its call, the lock that stands in its way, and values of it that no log line may hold. */
	record Command(Callable<Result> call, Callable<? extends AutoCloseable> hold, List<String> values) {
	}

	/** An answer and the time it took. */
	record Timed(Result answer, long millis) {
	}

	private final ScheduledExecutorService releases = Executors.newScheduledThreadPool(4);
	private final JdbcTemplate jdbc;

	ListingLockWaits(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public void close() {
		releases.shutdownNow();
	}

	/** Closing a hold a second time does nothing, so the test's own try may close it too. */
	ScheduledFuture<?> releaseAfter(AutoCloseable held, long millis) {
		return releases.schedule(() -> {
			held.close();
			return null;
		}, millis, TimeUnit.MILLISECONDS);
	}

	/** The answer while the lock is held, which it is until {@link #LET_GO_MILLIS} at the latest. */
	Timed whileHeld(AutoCloseable held, Callable<Result> call) throws Exception {
		ScheduledFuture<?> letGo = releaseAfter(held, LET_GO_MILLIS);
		Timed timed = timed(call);
		letGo.cancel(false);
		return timed;
	}

	static Timed timed(Callable<Result> call) throws Exception {
		long start = System.nanoTime();
		Result answer = call.call();
		return new Timed(answer, millisSince(start));
	}

	static long millisSince(long start) {
		return Duration.ofNanos(System.nanoTime() - start).toMillis();
	}

	/**
	 * The lower bound only shows that the wait was real and not refused at once; the database measures the limit with its
	 * own clock, so it stays half a second under it.
	 */
	static void assertRefusedInTime(Timed refused) {
		assertChangeInProgress(refused);
		assertTrue(refused.millis() >= 2_500 && refused.millis() < 6_800, "ended after " + refused.millis() + " ms");
	}

	static void assertChangeInProgress(Timed refused) {
		Result answer = refused.answer();
		assertEquals("503 CHANGE_IN_PROGRESS", answer.status() + " " + answer.body().path("code").asString(),
				"after " + refused.millis() + " ms: " + answer.rawBody());
		assertEquals("2", answer.header("Retry-After"));
		assertEquals("Somebody is changing this right now. Nothing was stored. Try again.",
				answer.body().path("message").asString());
		assertTrue(answer.body().path("errors").isEmpty(), answer.rawBody());
	}

	/** One line for operations, which tells this 503 from a fault; no value of the request. */
	static void assertOneWarning(String output, String logged, List<String> values) {
		assertFalse(output.contains("Caused by:"), "no stack trace");
		List<String> lines = output.lines().filter(line -> line.contains("WARN") || line.contains("ERROR")).toList();
		assertEquals(1, lines.stream().filter(line -> line.contains("A " + logged + " was refused: a row it needs was held"
				+ " for too long")).count(), lines.toString());
		for (String line : lines) {
			assertTrue(values.stream().noneMatch(line::contains), line);
		}
	}

	/** Every row of the listings, of the agreements and of the outbox; not the jobs' own tables. */
	String storedRows() {
		StringBuilder all = new StringBuilder();
		for (String table : jdbc.queryForList("select table_name from information_schema.tables where table_schema ="
				+ " current_schema() and (table_name like 'listing%' or table_name like 'brokerage\\_%'"
				+ " or table_name = 'outbox_events') and table_name not in ('listing_evaluation_leases',"
				+ " 'listing_media_health') order by table_name", String.class)) {
			all.append(table).append('=').append(jdbc.queryForObject("select md5(coalesce(string_agg(r::text, '' order by"
					+ " r::text), '')) from " + table + " r", String.class)).append('\n');
		}
		return all.toString();
	}
}
