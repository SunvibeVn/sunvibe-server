package vn.sunvibe.survey.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.infrastructure.media.PhotoVariantReadAdapter;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.S3ClientSettings;
import vn.sunvibe.media.store.S3MediaObjectStore;
import vn.sunvibe.media.store.S3PublicMediaObjectStore;
import vn.sunvibe.media.store.StoreUnavailableException;

/**
 * The total deadline of a store call (listing-publish E06-S14 spec 3.5, 5.8; E06S14-D8): the idle timeout of a client
 * never ends an answer that sends a byte now and then. A JDK server plays the store; its whole answer would take 60 s, so
 * the bound of 8 s is generous to a slow machine and still proves the deadline.
 */
class S3MediaObjectStoreDeadlineTest {

	private static final Duration BOUND = Duration.ofSeconds(8);
	private static final int DRIPPED_BYTES = 300;

	private final CountDownLatch over = new CountDownLatch(1);
	private ExecutorService threads;
	private HttpServer server;

	@BeforeEach
	void start() throws IOException {
		threads = Executors.newCachedThreadPool();
		server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.setExecutor(threads);
	}

	@AfterEach
	void stop() {
		over.countDown();
		server.stop(0);
		threads.shutdownNow();
	}

	@Test
	void publicStore_answerDrips_endsAtTheCallersTime() {
		answer(this::drip);
		try (S3PublicMediaObjectStore store = S3PublicMediaObjectStore.create(settings(null))) {

			StoreUnavailableException ended = assertEndsInTime(() -> store.list(null, 10, Duration.ofSeconds(1)));

			assertEquals(StoreUnavailableException.CONNECTION, ended.code());
		}
	}

	@Test
	void createWithDeadline_noAnswer_endsAtTheDeadline() {
		answer(exchange -> awaitTheEnd());
		try (S3MediaObjectStore store = S3MediaObjectStore.createWithDeadline(settings("sv-quarantine"),
				Duration.ofSeconds(1))) {

			StoreUnavailableException ended = assertEndsInTime(() -> store.get(Bucket.MEDIA, "media/1/1/PREVIEW"));

			assertEquals(StoreUnavailableException.CONNECTION, ended.code());
		}
	}

	/** The body is read after the call has answered, so the reader ends it itself, by the abort: a close would read on. */
	@Test
	void privateReader_bodyDrips_abortedAtTheDeadline() {
		answer(this::drip);
		Duration deadline = Duration.ofSeconds(1);
		try (PhotoVariantReadAdapter reader = new PhotoVariantReadAdapter(
				S3MediaObjectStore.createWithDeadline(settings("sv-quarantine"), deadline), deadline)) {

			assertEndsInTime(PhotoStoreUnavailableException.class,
					() -> reader.read("01PHQT00000000000000000001", 1, VariantKind.PREVIEW, DRIPPED_BYTES));
		}
	}

	/** E06S14-P7: one request deletes a set of keys, so an answer of 200 can still hold a key that stayed. */
	@Test
	void publicStore_deleteAnswersOneErrorEntry_unavailable() {
		answer(exchange -> {
			byte[] body = ("<?xml version=\"1.0\" encoding=\"UTF-8\"?><DeleteResult><Error><Key>b</Key>"
					+ "<Code>InternalError</Code><Message>m</Message></Error></DeleteResult>").getBytes(StandardCharsets.UTF_8);
			exchange.getRequestBody().readAllBytes();
			exchange.getResponseHeaders().set("Content-Type", "application/xml");
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		try (S3PublicMediaObjectStore store = S3PublicMediaObjectStore.create(settings(null))) {
			StoreUnavailableException failed = assertThrows(StoreUnavailableException.class,
					() -> store.delete(List.of("a", "b"), Duration.ofSeconds(5)));

			assertEquals(StoreUnavailableException.REFUSED, failed.code());
		}
	}

	private static StoreUnavailableException assertEndsInTime(Executable call) {
		return assertEndsInTime(StoreUnavailableException.class, call);
	}

	private static <T extends Exception> T assertEndsInTime(Class<T> failure, Executable call) {
		long start = System.nanoTime();
		T ended = assertThrows(failure, call);
		Duration took = Duration.ofNanos(System.nanoTime() - start);
		assertTrue(took.compareTo(BOUND) < 0, "ended after " + took);
		return ended;
	}

	private interface Answer {
		void to(HttpExchange exchange) throws IOException, InterruptedException;
	}

	private void answer(Answer answer) {
		server.createContext("/", exchange -> {
			try {
				answer.to(exchange);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		});
		server.start();
	}

	/** A 200 with its length, then one byte every 200 ms. */
	private void drip(HttpExchange exchange) throws IOException, InterruptedException {
		exchange.sendResponseHeaders(200, DRIPPED_BYTES);
		try (OutputStream body = exchange.getResponseBody()) {
			for (int sent = 0; sent < DRIPPED_BYTES && !over.await(200, TimeUnit.MILLISECONDS); sent++) {
				body.write(' ');
				body.flush();
			}
		}
	}

	private void awaitTheEnd() throws InterruptedException {
		over.await(60, TimeUnit.SECONDS);
	}

	/** Its idle timeout is far above the bound, so only a deadline ends a call here. */
	private S3ClientSettings settings(String quarantineBucketOrNull) {
		return new S3ClientSettings(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "us-east-1",
				quarantineBucketOrNull, "sv-bucket", "test-id-0000", "test-secret-0000", 2, Duration.ofSeconds(5),
				Duration.ofSeconds(60));
	}
}
