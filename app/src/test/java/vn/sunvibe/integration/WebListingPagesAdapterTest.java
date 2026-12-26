package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import vn.sunvibe.integration.WebListingPagesAdapter.Timeouts;

/**
 * The signed call to the web app and the page check (listing-detail E07-S4 spec 4.3, E07S4-D4) against a real HTTP server
 * on this machine and a key pair made here: the exact request, only 204 dropping the pages, the status of a page as the web
 * app gives it, the ends of a call that gets no answer, and log lines that hold a code and a status and nothing else.
 */
class WebListingPagesAdapterTest {

	private static final String CODE = "TD-7K3M-Q9TX";
	private static final String WORDS = "can-ho-chung-cu-2-phong-ngu-phuong-hai-chau";
	private static final List<String> TAGS = List.of("listing-" + CODE, "listing-sitemap");
	private static final String KEY_ID = "page-0001";
	private static final String REVALIDATION = "/listing-pages/revalidation";
	private static final String ANSWER_BODY = "body-of-the-web-app";
	private static final Timeouts SHORT = new Timeouts(Duration.ofMillis(300), Duration.ofMillis(300), Duration.ofMillis(300));

	/** What the server received, its header names in lower case. */
	private record Received(String method, String target, Map<String, List<String>> headers, byte[] body) {

		String header(String name) {
			List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
			return values == null ? null : String.join("|", values);
		}
	}

	private final List<Received> received = new CopyOnWriteArrayList<>();
	private final CountDownLatch release = new CountDownLatch(1);
	private final ExecutorService threads = Executors.newCachedThreadPool();
	private final ListAppender<ILoggingEvent> log = new ListAppender<>();
	private volatile Consumer<HttpExchange> answer = exchange -> status(exchange, 204);

	private KeyPair pair;
	private HttpServer server;
	private URI origin;

	@BeforeEach
	void start() throws IOException, GeneralSecurityException {
		pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
		server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.setExecutor(threads);
		server.createContext("/", exchange -> {
			Map<String, List<String>> headers = new TreeMap<>();
			exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(Locale.ROOT), List.copyOf(values)));
			received.add(new Received(exchange.getRequestMethod(), exchange.getRequestURI().toString(), headers,
					exchange.getRequestBody().readAllBytes()));
			try (exchange) {
				answer.accept(exchange);
			}
		});
		server.start();
		origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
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

	// ==================== the signed call ====================

	@Test
	void drop_call_exactHeadersAndSignedBytes() throws GeneralSecurityException {
		adapter().drop(TAGS);

		assertEquals(1, received.size());
		Received call = received.getFirst();
		assertEquals("POST " + REVALIDATION, call.method() + " " + call.target());
		assertEquals("application/json", call.header("Content-Type"));
		assertEquals("43space-listing-pages", call.header("User-Agent"));
		assertEquals(KEY_ID, call.header("X-Sunvibe-Key-Id"));
		assertEquals("{\"tags\":[\"listing-TD-7K3M-Q9TX\",\"listing-sitemap\"]}", new String(call.body(), StandardCharsets.UTF_8));
		// So no cookie, no service key and nothing else goes along
		assertEquals(Set.of("content-length", "content-type", "host", "user-agent", "x-sunvibe-key-id", "x-sunvibe-signature",
				"x-sunvibe-timestamp"), call.headers().keySet());

		String timestamp = call.header("X-Sunvibe-Timestamp");
		assertTrue(timestamp.matches("[0-9]{10}"), "whole seconds");
		assertTrue(Math.abs(Instant.now().getEpochSecond() - Long.parseLong(timestamp)) <= 5, "the time of the call");
		byte[] signature = Base64.getDecoder().decode(call.header("X-Sunvibe-Signature"));
		assertEquals(64, signature.length);
		assertEquals(Base64.getEncoder().encodeToString(signature), call.header("X-Sunvibe-Signature"), "standard, with padding");
		assertTrue(verifies(timestamp, call.body(), signature));
		byte[] changed = call.body().clone();
		changed[changed.length - 3] ^= 1;
		assertFalse(verifies(timestamp, changed, signature));
	}

	@Test
	void drop_answer204_returnsWithoutALogLine() {
		adapter().drop(List.of("listings"));

		assertEquals("{\"tags\":[\"listings\"]}", new String(received.getFirst().body(), StandardCharsets.UTF_8));
		assertEquals(List.of(), lines());
	}

	@Test
	void drop_otherAnswers_throw() {
		for (int status : List.of(200, 401, 500)) {
			answer = exchange -> status(exchange, status);

			assertRefused(assertThrows(IllegalStateException.class, () -> adapter().drop(TAGS), String.valueOf(status)));
			assertEquals("LISTING_PAGE_REVALIDATION_FAILED status=" + status, lines().getLast());
		}
		assertEquals(3, received.size());
	}

	@Test
	void drop_redirect_throwsSecondAddressNeverCalled() {
		for (int status : List.of(302, 307, 308)) {
			answer = exchange -> redirect(exchange, status, exchange.getRequestURI().getPath().equals(REVALIDATION));

			assertThrows(IllegalStateException.class, () -> adapter().drop(TAGS), String.valueOf(status));
			assertEquals("LISTING_PAGE_REVALIDATION_FAILED status=" + status, lines().getLast());
		}
		assertEquals(List.of(REVALIDATION, REVALIDATION, REVALIDATION), received.stream().map(Received::target).toList());
	}

	@Test
	void drop_slowAnswer_throws() {
		answer = this::hold;

		assertRefused(assertThrows(IllegalStateException.class, () -> adapter(origin, SHORT).drop(TAGS)));
		assertEquals(List.of("LISTING_PAGE_REVALIDATION_FAILED status=0"), lines());
	}

	@Test
	void drop_noServer_throws() throws IOException {
		assertRefused(assertThrows(IllegalStateException.class, () -> adapter(nobody(), SHORT).drop(TAGS)));
		assertEquals(List.of("LISTING_PAGE_REVALIDATION_FAILED status=0"), lines());
	}

	/** Spec 4.3: 1 to 4 tags of three known forms, so the body needs no escaping; the refusal names no tag. */
	@Test
	void drop_tagOfNoKnownForm_refusedBeforeACall() {
		for (List<String> tags : List.of(List.<String>of(), List.of("listings", "listings", "listings", "listings", "listings"),
				List.of("listing-td-7k3m-q9tx"), List.of("listing-"), List.of("listings\"]}"), List.of("listings", "other"))) {
			assertRefused(assertThrows(IllegalArgumentException.class, () -> adapter().drop(tags)));
		}
		assertEquals(List.of(), received);
	}

	// ==================== the page check ====================

	@Test
	void pageStatus_exactAddress_withAndWithoutWords() {
		answer = exchange -> status(exchange, 404);

		assertEquals(404, adapter().pageStatus(WORDS, CODE));
		assertEquals(404, adapter().pageStatus("", CODE));

		assertEquals(List.of("GET /properties/can-ho-chung-cu-2-phong-ngu-phuong-hai-chau-td-7k3m-q9tx",
				"GET /properties/td-7k3m-q9tx"), received.stream().map(call -> call.method() + " " + call.target()).toList());
		for (Received call : received) {
			assertEquals("43space-listing-pages", call.header("User-Agent"));
			assertNull(call.header("Cookie"));
			assertEquals(Set.of(), call.headers().keySet().stream().filter(name -> name.startsWith("x-")
					|| name.equals("authorization")).collect(Collectors.toSet()), "no signature and no key");
			assertEquals(0, call.body().length);
		}
	}

	@Test
	void pageStatus_answers_statusAsGiven() {
		for (int status : List.of(404, 200, 500)) {
			answer = exchange -> status(exchange, status);

			assertEquals(status, adapter().pageStatus(WORDS, CODE));
		}
		received.clear();
		answer = exchange -> redirect(exchange, 308, exchange.getRequestURI().getPath().startsWith("/properties/"));

		assertEquals(308, adapter().pageStatus(WORDS, CODE));
		assertEquals(1, received.size(), "the redirect is not followed");
	}

	@Test
	void pageStatus_slowOrNoServer_zero() throws IOException {
		answer = this::hold;

		assertEquals(0, adapter(origin, SHORT).pageStatus(WORDS, CODE));
		assertEquals(0, adapter(nobody(), SHORT).pageStatus(WORDS, CODE));
	}

	/** No body is read, so a page that never ends holds nobody: the server is still writing when the status is there. */
	@Test
	void pageStatus_endlessBody_statusAtOnce() throws InterruptedException {
		AtomicBoolean ended = new AtomicBoolean();
		CountDownLatch cut = new CountDownLatch(1);
		answer = exchange -> {
			byte[] piece = new byte[8_192];
			try {
				exchange.sendResponseHeaders(200, 0);
				while (release.getCount() > 0) {
					exchange.getResponseBody().write(piece);
				}
				ended.set(true);
			} catch (IOException theCallerLeft) {
				cut.countDown();
			}
		};

		assertEquals(200, adapter().pageStatus(WORDS, CODE));
		assertTrue(cut.await(30, TimeUnit.SECONDS), "the connection is closed, not read on");
		assertFalse(ended.get());
	}

	@Test
	void pageStatus_malformedAddress_refusedBeforeACall() {
		for (String[] address : new String[][] { { "Can ho", CODE }, { "can-ho/..", CODE }, { "-can-ho", CODE },
				{ WORDS, "TD-7K3M-Q9T" }, { WORDS, "td-7k3m-q9tx" }, { null, CODE } }) {
			assertRefused(assertThrows(IllegalArgumentException.class, () -> adapter().pageStatus(address[0], address[1])));
		}
		assertEquals(List.of(), received);
	}

	// ==================== both ====================

	@Test
	void interrupt_eitherCall_throwsAndFlagStays() throws InterruptedException {
		for (Consumer<WebListingPagesAdapter> call : List.<Consumer<WebListingPagesAdapter>>of(web -> web.drop(TAGS),
				web -> web.pageStatus(WORDS, CODE))) {
			BlockingQueue<String> arrived = new LinkedBlockingQueue<>();
			answer = exchange -> {
				arrived.add("arrived");
				hold(exchange);
			};
			AtomicReference<RuntimeException> thrown = new AtomicReference<>();
			AtomicBoolean flag = new AtomicBoolean();
			WebListingPagesAdapter patient = adapter(origin,
					new Timeouts(Duration.ofMinutes(1), Duration.ofMinutes(1), Duration.ofMinutes(1)));
			Thread caller = new Thread(() -> {
				try {
					call.accept(patient);
				} catch (RuntimeException e) {
					thrown.set(e);
				}
				flag.set(Thread.currentThread().isInterrupted());
			});
			caller.start();
			assertEquals("arrived", arrived.poll(30, TimeUnit.SECONDS), "the call reached the server");
			caller.interrupt();
			caller.join(30_000);

			assertFalse(caller.isAlive());
			assertRefused(thrown.get());
			assertTrue(flag.get(), "the interrupt is passed on");
		}
	}

	/** One delivery makes both calls inside the outbox's time limit, and what the outbox may not finish it does again. */
	@Test
	void timeouts_production_twoThreeFiveUnderTheOutboxLimit() throws IOException {
		Timeouts production = WebListingPagesAdapter.to(origin, KEY_ID, pair.getPrivate()).timeouts;

		assertEquals(new Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(3), Duration.ofSeconds(5)), production);
		Duration outbox = DurationStyle.detectAndParse(String.valueOf(new YamlPropertySourceLoader()
				.load("application.yml", new ClassPathResource("application.yml")).getFirst()
				.getProperty("app.outbox.delivery.timeout")));
		assertEquals(Duration.ofSeconds(10), outbox);
		assertTrue(production.signal().plus(production.check()).compareTo(outbox) < 0);
	}

	@Test
	void off_isOffAndCallsNothing() {
		assertFalse(WebListingPagesAdapter.off().on());
		assertTrue(adapter().on());
		assertThrows(IllegalStateException.class, () -> WebListingPagesAdapter.off().drop(TAGS));
		assertThrows(IllegalStateException.class, () -> WebListingPagesAdapter.off().pageStatus(WORDS, CODE));
		assertEquals(List.of(), received);
	}

	/** Every line of the whole application while every failure happens: the code and the status, and nothing else. */
	@Test
	void logs_everyFailure_noKeySignatureCodeOrBody() throws IOException {
		for (int status : List.of(200, 401, 500)) {
			answer = exchange -> status(exchange, status);
			assertRefused(assertThrows(IllegalStateException.class, () -> adapter().drop(TAGS)));
			adapter().pageStatus(WORDS, CODE);
		}
		answer = this::hold;
		assertRefused(assertThrows(IllegalStateException.class, () -> adapter(origin, SHORT).drop(TAGS)));
		adapter(origin, SHORT).pageStatus(WORDS, CODE);
		assertRefused(assertThrows(IllegalStateException.class, () -> adapter(nobody(), SHORT).drop(TAGS)));
		adapter(nobody(), SHORT).pageStatus(WORDS, CODE);

		assertEquals(List.of("LISTING_PAGE_REVALIDATION_FAILED status=200", "LISTING_PAGE_REVALIDATION_FAILED status=401",
				"LISTING_PAGE_REVALIDATION_FAILED status=500", "LISTING_PAGE_REVALIDATION_FAILED status=0",
				"LISTING_PAGE_REVALIDATION_FAILED status=0"), lines());
		assertTrue(log.list.stream().allMatch(event -> event.getThrowableProxy() == null), "no line carries an exception");
	}

	// ==================== helpers ====================

	private WebListingPagesAdapter adapter() {
		return WebListingPagesAdapter.to(origin, KEY_ID, pair.getPrivate());
	}

	private WebListingPagesAdapter adapter(URI address, Timeouts timeouts) {
		return new WebListingPagesAdapter(address, KEY_ID, pair.getPrivate(), timeouts);
	}

	/** An address of this machine nobody listens on. */
	private static URI nobody() throws IOException {
		try (ServerSocket free = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			return URI.create("http://127.0.0.1:" + free.getLocalPort());
		}
	}

	private boolean verifies(String timestamp, byte[] body, byte[] signature) throws GeneralSecurityException {
		Signature check = Signature.getInstance("Ed25519");
		check.initVerify(pair.getPublic());
		check.update(("v1:" + timestamp + ":").getBytes(StandardCharsets.US_ASCII));
		check.update(body);
		return check.verify(signature);
	}

	/** The outbox may name an exception's class only, and still: no message and no cause quotes a value. */
	private static void assertRefused(RuntimeException refused) {
		assertNull(refused.getCause());
		String message = refused.getMessage().toLowerCase(Locale.ROOT);
		for (String value : List.of(CODE, WORDS, KEY_ID, "127.0.0.1", "properties", ANSWER_BODY, "listing-")) {
			assertFalse(message.contains(value.toLowerCase(Locale.ROOT)), "holds a value");
		}
	}

	private List<String> lines() {
		return log.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
	}

	private static Logger rootLogger() {
		return (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
	}

	private void hold(HttpExchange exchange) {
		try {
			release.await();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private static void status(HttpExchange exchange, int status) {
		byte[] body = status == 204 ? new byte[0] : ANSWER_BODY.getBytes(StandardCharsets.UTF_8);
		try {
			exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
			exchange.getResponseBody().write(body);
		} catch (IOException theCallerLeft) {
			// The status is what the test reads
		}
	}

	/** To an address that would answer 204, so following it would look like a success. */
	private static void redirect(HttpExchange exchange, int status, boolean first) {
		if (!first) {
			status(exchange, 204);
			return;
		}
		exchange.getResponseHeaders().set("Location", "/moved");
		status(exchange, status);
	}
}
