package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import vn.sunvibe.integration.CloudflareImageHostAdapter.Timeouts;
import vn.sunvibe.listing.core.application.shared.external.imagehost.ImageHostPort;
import vn.sunvibe.listing.core.application.shared.external.imagehost.ImageHostUnavailableException;

/**
 * Purging and asking the addresses of public photos (listing-publish E06-S14 spec 5.9, E06S14-D10). One HTTP server of this
 * machine plays both sides: the purge call of Cloudflare, and the image host, whose edge answers an address it keeps with 200
 * until that address is purged, whatever happened to the object behind it.
 */
class CloudflareImageHostAdapterTest {

	private static final String ZONE = "zone-0001";
	private static final String TOKEN = "test-token-0000";
	private static final String PURGE = "/api/zones/" + ZONE + "/purge_cache";
	private static final String IMAGE = "0000000000000000000000000000aaaa";
	private static final String KEY = IMAGE + "/1600.jpg";
	private static final String ANSWER_BODY = "body-of-the-image-host";
	private static final Duration ENOUGH = Duration.ofSeconds(30);
	private static final Duration SHORT = Duration.ofMillis(300);
	private static final Timeouts PATIENT = new Timeouts(Duration.ofMinutes(1), Duration.ofMinutes(1));

	private record Received(String method, String target, String authorizationOrNull, byte[] body) {
	}

	private final List<Received> purges = new CopyOnWriteArrayList<>();
	private final List<String> asked = new CopyOnWriteArrayList<>();
	/** The request paths the edge keeps. */
	private final Set<String> kept = ConcurrentHashMap.newKeySet();
	private final CountDownLatch release = new CountDownLatch(1);
	private final ExecutorService threads = Executors.newCachedThreadPool();
	private final ListAppender<ILoggingEvent> log = new ListAppender<>();
	private volatile Consumer<HttpExchange> purgeAnswer = exchange -> answer(exchange, 200, "{\"success\":true,\"errors\":[]}");
	private volatile Consumer<HttpExchange> imageAnswer = exchange -> answer(exchange,
			kept.contains(exchange.getRequestURI().toString()) ? 200 : 404, ANSWER_BODY);

	private HttpServer server;
	private URI baseUrl;

	@BeforeEach
	void start() throws IOException {
		server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.setExecutor(threads);
		server.createContext("/api/", exchange -> {
			Received call = new Received(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
					exchange.getRequestHeaders().getFirst("Authorization"), exchange.getRequestBody().readAllBytes());
			purges.add(call);
			files(call).forEach(address -> kept.remove(address.substring(baseUrl.toString().length())));
			try (exchange) {
				purgeAnswer.accept(exchange);
			}
		});
		server.createContext("/", exchange -> {
			asked.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
			try (exchange) {
				imageAnswer.accept(exchange);
			}
		});
		server.start();
		baseUrl = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
		log.start();
		rootLogger().addAppender(log);
	}

	@AfterEach
	void stop() {
		rootLogger().detachAppender(log);
		release.countDown();
		server.stop(0);
		threads.shutdownNow();
	}

	// ==================== the purge ====================

	@Test
	void purge_thirtyKeys_oneCallTheirAddresses() {
		List<String> keys = keys(30);

		host().purge(keys, ENOUGH);

		assertEquals(1, purges.size());
		Received call = purges.getFirst();
		assertEquals("POST " + PURGE, call.method() + " " + call.target());
		assertEquals("Bearer " + TOKEN, call.authorizationOrNull());
		assertEquals(keys.stream().map(key -> baseUrl + "/" + key).toList(), files(call));
		assertEquals(List.of(), lines());

		assertThrows(IllegalArgumentException.class, () -> host().purge(keys(31), ENOUGH));
		assertEquals(1, purges.size(), "one more than a call may hold: none is made");
		host().purge(List.of(), ENOUGH);
		assertEquals(1, purges.size(), "nothing to purge: no call");
	}

	/** Only 200 with the word that it succeeded counts; everything else may have left the address in the edge. */
	@Test
	void purge_everyAnswerButSuccess_unavailable() throws InterruptedException {
		Map<String, Consumer<HttpExchange>> answers = Map.of(
				"success is false", exchange -> answer(exchange, 200, "{\"success\":false,\"errors\":[{\"code\":1012}]}"),
				"success is a text", exchange -> answer(exchange, 200, "{\"success\":\"true\"}"),
				"no JSON", exchange -> answer(exchange, 200, "<html>" + ANSWER_BODY + "</html>"),
				"an empty body", exchange -> answer(exchange, 200, ""),
				"a redirect", exchange -> redirect(exchange, PURGE),
				"403", exchange -> answer(exchange, 403, "{\"success\":true}"),
				"429", exchange -> answer(exchange, 429, "{\"success\":true}"),
				"500", exchange -> answer(exchange, 500, "{\"success\":true}"));
		answers.forEach((name, given) -> {
			purges.clear();
			purgeAnswer = given;
			assertUnavailable(() -> host().purge(List.of(KEY), ENOUGH), name);
			assertEquals(1, purges.size(), name + ": asked once, nothing is followed or tried again");
		});

		purgeAnswer = this::hold;
		assertUnavailable(() -> host().purge(List.of(KEY), SHORT), "no answer in time");

		purgeAnswer = exchange -> drip(exchange, Duration.ofMillis(50));
		assertUnavailable(() -> host().purge(List.of(KEY), SHORT), "a body that does not end in time");

		CountDownLatch cut = new CountDownLatch(1);
		purgeAnswer = exchange -> {
			drip(exchange, Duration.ZERO);
			cut.countDown();
		};
		assertUnavailable(() -> patient().purge(List.of(KEY), Duration.ofMinutes(1)), "a body larger than the limit");
		assertTrue(cut.await(30, TimeUnit.SECONDS), "the connection is closed, not read on");
	}

	/** One call at a time for each instance (EG-1): who waits too long fails and has made none. */
	@Test
	void purge_whileAnotherRuns_waitsWithinItsTime() throws Exception {
		CountDownLatch arrived = new CountDownLatch(1);
		purgeAnswer = exchange -> {
			arrived.countDown();
			hold(exchange);
			answer(exchange, 200, "{\"success\":true}");
		};
		CloudflareImageHostAdapter host = patient();
		Future<?> first = threads.submit(() -> host.purge(List.of(KEY), Duration.ofMinutes(1)));
		assertTrue(arrived.await(30, TimeUnit.SECONDS));

		assertUnavailable(() -> host.purge(keys(2), SHORT), "the first call still runs");
		assertEquals(1, purges.size());

		release.countDown();
		first.get(30, TimeUnit.SECONDS);
		host.purge(keys(2), ENOUGH);
		assertEquals(2, purges.size(), "the next one gets its turn");
	}

	// ==================== the question for each address ====================

	@Test
	void statuses_cachedAddress_200UntilPurged404After() {
		String other = IMAGE + "/400.jpg";
		kept.addAll(Set.of("/" + KEY, "/" + other));

		assertEquals(Map.of(KEY, 200, other, 200), host().statuses(List.of(KEY, other), ENOUGH));
		host().purge(List.of(KEY), ENOUGH);

		assertEquals(Map.of(KEY, 404, other, 200), host().statuses(List.of(KEY, other), ENOUGH));
	}

	@Test
	void statuses_eachAnswer_itsStatusNoneIs0() {
		imageAnswer = exchange -> {
			switch (exchange.getRequestURI().getPath()) {
				case "/redirect.jpg" -> redirect(exchange, "/gone.jpg");
				case "/closed.jpg" -> exchange.close();
				case "/held.jpg" -> hold(exchange);
				case "/endless.jpg" -> drip(exchange, Duration.ZERO);
				case "/error.jpg" -> answer(exchange, 500, ANSWER_BODY);
				case "/there.jpg" -> answer(exchange, 200, ANSWER_BODY);
				default -> answer(exchange, 404, ANSWER_BODY);
			}
		};

		assertEquals(Map.of("gone.jpg", 404, "there.jpg", 200, "redirect.jpg", 302, "error.jpg", 500, "endless.jpg", 200),
				host().statuses(List.of("gone.jpg", "there.jpg", "redirect.jpg", "error.jpg", "endless.jpg"), ENOUGH));
		assertEquals(Map.of("closed.jpg", 0, "held.jpg", 0), host().statuses(List.of("closed.jpg", "held.jpg"), SHORT));
		assertEquals(1, asked.stream().filter("GET /gone.jpg"::equals).count(), "the redirect is not followed");
	}

	@Test
	void statuses_twentyKeys_atMostTenAtOnce() {
		AtomicInteger running = new AtomicInteger();
		AtomicInteger most = new AtomicInteger();
		CountDownLatch ten = new CountDownLatch(10);
		imageAnswer = exchange -> {
			most.accumulateAndGet(running.incrementAndGet(), Math::max);
			ten.countDown();
			await(ten);
			running.decrementAndGet();
			answer(exchange, 404, ANSWER_BODY);
		};
		List<String> keys = keys(20);

		Map<String, Integer> statuses = patient().statuses(keys, Duration.ofMinutes(1));

		assertEquals(keys, List.copyOf(statuses.keySet()), "in the order asked");
		assertEquals(Set.of(404), Set.copyOf(statuses.values()));
		assertEquals(10, most.get());
	}

	/** The time is that of the whole question: what it does not reach is not asked, and is no 404. */
	@Test
	void statuses_timeUsedUp_restNotAsked() {
		imageAnswer = this::hold;
		List<String> keys = keys(12);

		Map<String, Integer> statuses = patient().statuses(keys, SHORT);

		assertEquals(keys, List.copyOf(statuses.keySet()));
		assertEquals(Set.of(0), Set.copyOf(statuses.values()));
		assertTrue(asked.size() <= 10, "asked " + asked.size());
		asked.clear();
		assertEquals(Map.of(KEY, 0), patient().statuses(List.of(KEY), Duration.ZERO));
		assertEquals(List.of(), asked);
	}

	// ==================== the address of a key ====================

	/** The sweep purges and asks for foreign keys too (spec 5.11): whatever they hold, the call goes to the image host alone. */
	@Test
	void address_foreignKey_encodedOnTheHost() throws Exception {
		Map<String, String> paths = Map.of(
				".." + "/x", "/%2E%2E/x",
				"./x", "/%2E/x",
				"a b/ä?#.jpg", "/a%20b/%C3%A4%3F%23.jpg",
				"x@y", "/x%40y",
				"a%2Fb\\c", "/a%252Fb%5Cc");
		paths.forEach((key, path) -> {
			asked.clear();

			assertEquals(Map.of(key, 404), host().statuses(List.of(key), ENOUGH), path);

			assertEquals(List.of("GET " + path), asked);
			assertPurgedAddress(key, path);
		});

		// Some releases of the JDK answer 400 to a path that starts with // before a handler sees it, so its server is not asked
		assertPurgedAddress("//evil.test/x", "///evil.test/x");
		assertEquals("GET ///evil.test/x HTTP/1.1", requestLineFor("//evil.test/x"));
	}

	// ==================== the two other kinds of host ====================

	/** With the local store there is no edge to purge, and the question stays (spec 5.9). */
	@Test
	void local_purge_noCallAskStays() {
		CloudflareImageHostAdapter local = CloudflareImageHostAdapter.local(baseUrl);
		kept.add("/" + KEY);

		local.purge(List.of(KEY), ENOUGH);

		assertEquals(List.of(), purges);
		assertEquals(Map.of(KEY, 200), local.statuses(List.of(KEY), ENOUGH));
		assertThrows(IllegalArgumentException.class, () -> local.purge(keys(31), ENOUGH));
	}

	@Test
	void notConfigured_eachCall_unavailable() {
		ImageHostPort none = CloudflareImageHostAdapter.notConfigured();

		assertUnavailable(() -> none.purge(List.of(KEY), ENOUGH), "purge");
		assertUnavailable(() -> none.statuses(List.of(KEY), ENOUGH), "statuses");
	}

	// ==================== both calls ====================

	@Test
	void failure_exceptionAndLog_nameNoAddressTokenOrBody() {
		for (int status : List.of(200, 403, 500)) {
			purgeAnswer = exchange -> answer(exchange, status, ANSWER_BODY);
			assertUnavailable(() -> host().purge(List.of(KEY), ENOUGH), "status " + status);
		}
		purgeAnswer = this::hold;
		assertUnavailable(() -> host().purge(List.of(KEY), SHORT), "no answer");
		imageAnswer = this::hold;
		host().statuses(List.of(KEY), SHORT);

		assertEquals(List.of("LISTING_IMAGE_PURGE_FAILED status=200", "LISTING_IMAGE_PURGE_FAILED status=403",
				"LISTING_IMAGE_PURGE_FAILED status=500", "LISTING_IMAGE_PURGE_FAILED status=0"), lines());
		assertTrue(log.list.stream().allMatch(event -> event.getThrowableProxy() == null), "no line carries an exception");
		assertFalse(host().toString().contains(TOKEN));
	}

	@Test
	void interrupted_whileAsking_endsAndKeepsTheFlag() throws InterruptedException {
		BlockingQueue<String> arrived = new LinkedBlockingQueue<>();
		imageAnswer = exchange -> {
			arrived.add("asked");
			hold(exchange);
		};
		purgeAnswer = imageAnswer;
		for (Consumer<ImageHostPort> call : List.<Consumer<ImageHostPort>>of(
				host -> host.statuses(List.of(KEY), Duration.ofMinutes(1)),
				host -> host.purge(List.of(KEY), Duration.ofMinutes(1)))) {
			AtomicReference<RuntimeException> thrown = new AtomicReference<>();
			AtomicBoolean flag = new AtomicBoolean();
			Thread caller = new Thread(() -> {
				try {
					call.accept(patient());
				} catch (RuntimeException e) {
					thrown.set(e);
				}
				flag.set(Thread.currentThread().isInterrupted());
			});
			caller.start();
			assertEquals("asked", arrived.poll(30, TimeUnit.SECONDS));

			caller.interrupt();
			caller.join(30_000);

			assertFalse(caller.isAlive());
			assertEquals(ImageHostUnavailableException.class, thrown.get().getClass());
			assertTrue(flag.get(), "the interrupt is passed on");
		}
	}

	/** Spec 3.5: a call takes 10 s at most, however much time its caller has. */
	@Test
	void timeouts_production_twoAndTenSeconds() {
		assertEquals(new Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(10)), host().timeouts);

		purgeAnswer = this::hold;
		imageAnswer = this::hold;
		CloudflareImageHostAdapter hasty = host(new Timeouts(SHORT, SHORT));
		assertUnavailable(() -> hasty.purge(List.of(KEY), Duration.ofDays(1)), "its own limit");
		assertEquals(Map.of(KEY, 0), hasty.statuses(List.of(KEY), Duration.ofDays(1)));
	}

	// ==================== helpers ====================

	private CloudflareImageHostAdapter host() {
		return CloudflareImageHostAdapter.cloudflare(baseUrl, URI.create(baseUrl + "/api"), ZONE, TOKEN);
	}

	private CloudflareImageHostAdapter patient() {
		return host(PATIENT);
	}

	private CloudflareImageHostAdapter host(Timeouts timeouts) {
		return new CloudflareImageHostAdapter(baseUrl, URI.create(baseUrl + "/api"), ZONE, TOKEN, timeouts);
	}

	private static List<String> keys(int count) {
		return IntStream.range(0, count).mapToObj(index -> "%032d/400.jpg".formatted(index)).toList();
	}

	private static List<String> files(Received call) {
		List<String> files = new ArrayList<>();
		JsonNode body = JsonMapper.builder().build().readTree(call.body());
		assertEquals(Set.of("files"), Set.copyOf(body.propertyNames()), "nothing but the addresses is sent");
		body.path("files").forEach(address -> files.add(address.stringValue()));
		return files;
	}

	private void assertPurgedAddress(String key, String path) {
		purges.clear();

		host().purge(List.of(key), ENOUGH);

		List<String> files = files(purges.getFirst());
		assertEquals(List.of(baseUrl + path), files);
		assertEquals(baseUrl.getAuthority(), URI.create(files.getFirst()).getAuthority());
	}

	/** The first line of the question for this key, as a bare socket in the place of the image host receives it. */
	private String requestLineFor(String key) throws Exception {
		try (ServerSocket imageHost = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			Future<String> requestLine = threads.submit(() -> {
				try (Socket asking = imageHost.accept()) {
					List<String> head = new BufferedReader(new InputStreamReader(asking.getInputStream(), StandardCharsets.US_ASCII))
							.lines().takeWhile(line -> !line.isEmpty()).toList();
					asking.getOutputStream().write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
							.getBytes(StandardCharsets.US_ASCII));
					return head.getFirst();
				}
			});
			CloudflareImageHostAdapter.local(URI.create("http://127.0.0.1:" + imageHost.getLocalPort()))
					.statuses(List.of(key), ENOUGH);
			return requestLine.get(30, TimeUnit.SECONDS);
		}
	}

	/** Neither the text nor a cause holds a value; the outbox may name the class alone, and still. */
	private void assertUnavailable(Runnable call, String name) {
		ImageHostUnavailableException refused = assertThrows(ImageHostUnavailableException.class, call::run, name);
		assertNull(refused.getCause(), name);
		for (String value : List.of(TOKEN, ZONE, IMAGE, "127.0.0.1", ANSWER_BODY)) {
			assertFalse(refused.getMessage().contains(value), name + ": holds a value");
		}
	}

	private List<String> lines() {
		return log.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
	}

	private static Logger rootLogger() {
		return (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
	}

	private void hold(HttpExchange exchange) {
		await(release);
	}

	private static void await(CountDownLatch latch) {
		try {
			latch.await();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	/** Writes spaces until the caller leaves or the test ends. */
	private void drip(HttpExchange exchange, Duration pause) {
		byte[] piece = new byte[pause.isZero() ? 8_192 : 1];
		java.util.Arrays.fill(piece, (byte) ' ');
		try {
			exchange.sendResponseHeaders(200, 0);
			while (!release.await(pause.toMillis(), TimeUnit.MILLISECONDS)) {
				exchange.getResponseBody().write(piece);
				exchange.getResponseBody().flush();
			}
		} catch (IOException theCallerLeft) {
			// What the test waits for
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private static void answer(HttpExchange exchange, int status, String text) {
		byte[] body = text.getBytes(StandardCharsets.UTF_8);
		try {
			exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
			exchange.getResponseBody().write(body);
		} catch (IOException theCallerLeft) {
			// The status is what the test reads
		}
	}

	private static void redirect(HttpExchange exchange, String to) {
		exchange.getResponseHeaders().set("Location", to);
		answer(exchange, 302, "{\"success\":true}");
	}
}
