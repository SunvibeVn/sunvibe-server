package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.listing.core.infrastructure.security.HmacListingReportHasher;

/**
 * The repeat absorber's lock on PostgreSQL (listing-detail E07-S2 spec 5.6, E07S2-D6; RP-8: two concurrent same-key
 * reports add one row). The test holds the report key's transaction-scoped advisory lock in its own transaction
 * ({@link AgreementStopApiTestBase.Hold}); the POST, sent from another thread to the IPv4 loopback, is shown waiting for
 * that lock in {@code pg_locks} of this database; the holder then writes a same-key report and commits, and the POST,
 * which takes the lock only now, finds that report and stores nothing. A sleep proves no order (testing.md); a Linux run
 * is required (SV-068). Needs Docker.
 */
class ListingReportConcurrencyPostgresTest extends ListingStopApiTestBase {

	private static final String REPORTS = "/api/v1/public/listing-reports";
	private static final String CLIENT_ADDRESS = "127.0.0.1";
	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Autowired
	HmacListingReportHasher hasher;

	@Override
	String phonePrefix() {
		return "0866";
	}

	@Test
	void submit_sameKeyHeldByAnotherTransaction_waitsThenAbsorbed() throws Exception {
		String listingId = liveListing().listingId();
		String code = publicCodeOf(listingId);
		String ipHash = hasher.hashAddress(CLIENT_ADDRESS);
		String key = "listing-report:" + listingId + ":SUSPECTED_SCAM:" + ipHash;
		Future<Result> post;
		try (Hold hold = new Hold("select 1 from (select pg_advisory_xact_lock(hashtextextended(?, 0))) as held", key)
				.beforeCommit(() -> jdbc.update("insert into listing_reports (id, listing_id, category, ip_hash, source,"
						+ " created_at) values (?, ?, 'SUSPECTED_SCAM', ?, 'PAGE', ?)", ids.generateId(), listingId, ipHash,
						Timestamp.from(Instant.now())))) {
			post = executor.submit(() -> submit(code));
			awaitUngrantedAdvisoryLock();
			assertFalse(post.isDone(), "the report finished while the test held its key");
		}

		Result answer = post.get(60, TimeUnit.SECONDS);

		assertEquals(202, answer.status(), answer.rawBody());
		assertEquals(1, count("select count(*) from listing_reports where listing_id = ?", listingId));
	}

	/** The anonymous POST of a report without a contact to the IPv4 loopback, so the server hashes 127.0.0.1. */
	private Result submit(String code) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("listingCode", code);
		body.put("category", "SUSPECTED_SCAM");
		return api.send(HttpRequest.newBuilder(api.ipv4Uri(REPORTS))
				.timeout(Duration.ofSeconds(60))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body), StandardCharsets.UTF_8))
				.build());
	}

	/** Polls every 50 ms, up to 10 s, until this database shows an advisory lock that is waited for. */
	private void awaitUngrantedAdvisoryLock() throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (System.nanoTime() < deadline) {
			if (count("select count(*) from pg_locks where locktype = 'advisory' and not granted and database ="
					+ " (select oid from pg_database where datname = current_database())") > 0) {
				return;
			}
			Thread.sleep(50);
		}
		throw new AssertionError("the report never waited for the held key");
	}
}
