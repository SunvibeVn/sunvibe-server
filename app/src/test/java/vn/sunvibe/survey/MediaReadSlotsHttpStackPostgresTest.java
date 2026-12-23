package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.logging.CorrelationId;
import vn.sunvibe.survey.ChecklistApiTestSupport.Visit;
import vn.sunvibe.media.store.MediaObjectStore;
import vn.sunvibe.survey.core.application.exception.media.MediaRateLimitedException;
import vn.sunvibe.survey.core.application.exception.media.MediaServerBusyException;
import vn.sunvibe.survey.core.application.shared.media.MediaReadSlots;
import vn.sunvibe.survey.core.presentation.exception.SurveyExceptionHandler;

/**
 * Content GETs through the real HTTP stack with a Hikari pool of two connections (survey-media spec A-25, ADR-011
 * decision 2; SM-20 read half; plan Task A17): slow readers hold no connection, the read slots refuse at once without
 * a store call, a stalled stream's store stream is closed after the no-progress timeout and a slow FULL at its
 * deadline (both set short here: the context of {@code MediaUploadHttpStackPostgresTest}). The GET client's own pool
 * and its 2 s acquisition timeout, and a probe completing while that pool is exhausted, are proven at the adapter by
 * {@code MinioMediaObjectStoreTest}. Needs Docker.
 */
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
			"spring.flyway.enabled=true",
			"spring.jpa.hibernate.ddl-auto=validate",
			"app.security.rate-limit.enabled=false",
			MediaApiTestBase.STORE,
			MediaApiTestBase.NO_BACKGROUND_SWEEP,
			MediaApiTestBase.NO_BACKGROUND_SWEEP_INTERVAL,
			MediaApiTestBase.NO_BACKGROUND_PROBES,
			MediaApiTestBase.NO_BACKGROUND_DELETION,
			MediaApiTestBase.NO_BACKGROUND_LISTING,
			MediaApiTestBase.STORE_ROOT,
			MediaApiTestBase.SPOOL_DIR,
			"spring.datasource.hikari.maximum-pool-size=2",
			"spring.datasource.hikari.connection-timeout=10000",
			MediaApiTestBase.NO_PROGRESS,
			MediaApiTestBase.FULL_DEADLINE })
@ActiveProfiles("test")
@Import({PostgresContainerConfig.class, MediaTestSwitches.Config.class})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MediaReadSlotsHttpStackPostgresTest {

	private static final byte[] BIG_FULL = MediaApiTestSupport.bytes(8 * 1024 * 1024, 41);
	private static final byte[] PREVIEW = MediaApiTestSupport.bytes(1_000, 42);
	private static final byte[] THUMBNAIL = MediaApiTestSupport.bytes(500, 43);

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private UserDomainRepository userRepository;

	@Autowired
	private BCryptPasswordEncoder passwordEncoder;

	@Autowired
	private IdGenerator<String> ulidGenerator;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private MediaTestStore store;

	@Autowired
	private MediaReadSlots slots;

	private SurveyApiTestSupport survey;
	private ChecklistApiTestSupport checklists;
	private MediaApiTestSupport media;
	private TestUser leader;
	private final List<TestUser> readers = new ArrayList<>();
	private final List<String> readerChecklists = new ArrayList<>();
	private final List<Socket> open = new ArrayList<>();

	@BeforeAll
	void setUp() throws Exception {
		AcquisitionApiTestSupport api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder,
				ulidGenerator);
		survey = new SurveyApiTestSupport(api, jdbc, "0983");
		checklists = new ChecklistApiTestSupport(survey, jdbc, ulidGenerator::generateId);
		media = new MediaApiTestSupport(checklists, jdbc);
		leader = survey.user("Slots Leader", "SALE_LEADER");
		for (int i = 0; i < 6; i++) {
			TestUser reader = survey.user("Slots Reader " + i, "SALE");
			readers.add(reader);
			Visit visit = checklists.visited(leader, reader);
			readerChecklists.add(checklists.started(reader, visit.appointmentId()));
		}
	}

	@AfterEach
	void closeReaders() throws Exception {
		for (Socket socket : open) {
			socket.close();
		}
		open.clear();
		try {
			awaitEverySlotFree();
		} finally {
			store.reset();
		}
	}

	@AfterAll
	void tearDown() {
		survey.cleanUp();
	}

	@Test
	void thirtyTwoSlowReaders_holdNoConnection_loginAndLeadAnswer_thirtyThirdGet503AtOnceNoStoreCall()
			throws Exception {
		for (int user = 0; user < 6; user++) {
			for (int n = 0; n < (user < 5 ? 6 : 2); n++) {
				stall(user);
			}
		}
		awaitServingReads(32);

		TestUser fresh = checklists.api().createUser("Slots Fresh Login", UserStatus.ACTIVE, "SALE");
		try {
			long loginStart = System.nanoTime();
			checklists.api().logIn(fresh);
			long loginMillis = Duration.ofNanos(System.nanoTime() - loginStart).toMillis();
			long leadsStart = System.nanoTime();
			Result leads = checklists.api().get(leader, SurveyApiTestSupport.LEADS);
			long leadsMillis = Duration.ofNanos(System.nanoTime() - leadsStart).toMillis();
			// SV-066: the timings are recorded in the test output
			System.out.println("SV-066 while 32 reads stall: login " + loginMillis + " ms, lead list " + leadsMillis
					+ " ms");
			assertEquals(200, leads.status(), leads.rawBody());
			assertTrue(loginMillis < 5_000 && leadsMillis < 5_000, loginMillis + " / " + leadsMillis);
		} finally {
			AcquisitionApiTestSupport.deleteUsers(jdbc, List.of(fresh.userId()));
		}

		String extra = ready(5);
		Map<String, String> refused = rawGet(readers.get(5), extra, false);
		assertEquals("503", refused.get(":status"), refused.toString());
		assertTrue(Long.parseLong(refused.get("retry-after")) > 0);
		assertEquals(32, store.servingReads.get(), "the 33rd read made no store call");
	}

	@Test
	void seventhGetOfUser_429ConcurrencyNoStoreCall() throws Exception {
		for (int n = 0; n < 6; n++) {
			stall(0);
		}
		awaitServingReads(6);

		String seventh = ready(0);
		Map<String, String> refused = rawGet(readers.get(0), seventh, false);

		assertEquals("429", refused.get(":status"), refused.toString());
		assertTrue(Long.parseLong(refused.get("retry-after")) > 0);
		assertEquals(6, store.servingReads.get());
	}

	/** Which of the two bounds ends a read is SurveyMediaReadControllerStreamTest's to show; here it is the real stream. */
	@Test
	void stalledStream_endedByTheWatchdog_r2StreamReleased() throws Exception {
		stall(1);

		awaitStoreStreamsEnded(1);
	}

	/**
	 * spec A-25 (code review I1, security review I-2): the watchdog ends a stalled read's store stream, but the read's
	 * slots stay taken while its request thread is still blocked writing to the client, so the caps bound the blocked
	 * threads.
	 */
	@Test
	void stalledClients_slotsHeldWhileRequestThreadsBlocked_seventhStill429() throws Exception {
		for (int n = 0; n < 6; n++) {
			stall(4);
		}
		awaitStoreStreamsEnded(6);

		String seventh = ready(4);
		Map<String, String> refused = rawGet(readers.get(4), seventh, false);

		assertEquals("429", refused.get(":status"), "the blocked request threads keep their slots: " + refused);
	}

	/**
	 * SV-292: how long a client that stops reading keeps its slots. The no-progress timeout (2 s here) ends the store
	 * stream only; the blocked write ends at Tomcat's write timeout, its {@code connection-timeout} (60 s unless set),
	 * and the first slot comes back then, not later.
	 */
	@Test
	void stalledClients_aSlotIsFreedAtTheContainerWriteTimeout() throws Exception {
		for (int n = 0; n < 6; n++) {
			stall(3);
		}
		awaitServingReads(6);
		String seventh = ready(3);
		long stalledAt = System.nanoTime();
		Map<String, String> answer = rawGet(readers.get(3), seventh, false);
		while (answer.get(":status").equals("429") && Duration.ofNanos(System.nanoTime() - stalledAt).toSeconds() < 90) {
			Thread.sleep(500);
			answer = rawGet(readers.get(3), seventh, false);
		}
		long freedMillis = Duration.ofNanos(System.nanoTime() - stalledAt).toMillis();

		System.out.println("SV-292: the first slot of the stalled reads was free after " + freedMillis + " ms");
		assertEquals("200", answer.get(":status"), answer.toString());
		assertTrue(freedMillis >= 50_000 && freedMillis < 75_000, "freed after " + freedMillis + " ms");
	}

	/**
	 * spec A-25: a FULL whose store stream still makes progress (64 KB per 200 ms) is ended at its 6 s deadline, with
	 * its store stream. The client reads at once, so the end it sees is the server's: a slow client would see the
	 * bytes the kernel had already accepted long after the server stopped (about 2 MB on a Linux loopback, SV-068), and
	 * the server would stop it by the 2 s no-progress timeout before the deadline.
	 */
	@Test
	void slowFull_closedAtDeadline() throws Exception {
		String id = ready(2);
		store.slowServing.set(true);
		long start = System.nanoTime();
		long read = 0;
		try (Socket socket = new Socket()) {
			socket.connect(new InetSocketAddress("localhost", port));
			socket.setSoTimeout(15_000);
			socket.getOutputStream().write(("GET " + MediaApiTestSupport.MEDIA + "/" + id + "/content/full HTTP/1.1\r\n"
					+ "Host: localhost\r\nAuthorization: Bearer " + readers.get(2).secret() + "\r\n\r\n")
					.getBytes(StandardCharsets.US_ASCII));
			InputStream in = socket.getInputStream();
			byte[] chunk = new byte[64 * 1024];
			try {
				for (int n = in.read(chunk); n != -1; n = in.read(chunk)) {
					read += n;
				}
			} catch (IOException e) {
				// the server closed the stream
			}
		}
		long clientMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();

		assertTrue(read < BIG_FULL.length, "stopped before the whole variant: " + read);
		assertEquals(1, store.served.size(), "one store stream was opened");
		MediaTestStore.ServedStream served = store.served.get(0);
		assertTrue(served.closed(), "the store stream was closed");
		long closedMillis = Duration.ofNanos(served.closedAtNanos() - start).toMillis();
		assertTrue(closedMillis >= 5_000 && closedMillis <= 10_000,
				"the store stream was closed at the 6 s deadline, not by the no-progress timeout: " + closedMillis);
		assertTrue(clientMillis >= 5_000 && clientMillis <= 12_000, "the answer ended at the deadline: " + clientMillis);
	}

	@Test
	void noGetConnectionWithin2Seconds_503StoreUnavailableNoRow() throws Exception {
		String id = ready(3);
		store.failServing.set(true);

		Result refused = media.read(readers.get(3), id, "preview");

		assertEquals(503, refused.status(), refused.rawBody());
		assertEquals("MEDIA_STORE_UNAVAILABLE", refused.body().path("code").asString());
		assertEquals(0, jdbc.queryForObject("select count(*) from survey_access_logs where resource_id = ?",
				Integer.class, id));
	}

	@Test
	void probeCompletes_whileReadSlotsAreFull() throws Exception {
		for (int n = 0; n < 6; n++) {
			stall(4);
		}
		awaitServingReads(6);

		long start = System.nanoTime();
		store.probe(MediaObjectStore.Bucket.MEDIA);

		assertTrue(Duration.ofNanos(System.nanoTime() - start).toSeconds() < 2);
	}

	/**
	 * SV-268 (survey-media AC-5 of the client-abort spec): a FULL read the client resets after the first bytes, before
	 * the watchdog could fire, is one DEBUG line of the survey handler; no logger writes WARN or above for it, its store
	 * stream is closed and its read slots are free again (six further reads of the same user are all served).
	 */
	@Test
	void clientResetDuringFull_debugOnlyAndSlotsFree() throws Exception {
		String correlationId = "sv268-reset-" + System.nanoTime();
		Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
		Logger handlerLogger = (Logger) LoggerFactory.getLogger(SurveyExceptionHandler.class);
		Level handlerLevel = handlerLogger.getLevel();
		ListAppender<ILoggingEvent> logs = new CapturedLogs();
		logs.start();
		root.addAppender(logs);
		handlerLogger.setLevel(Level.DEBUG);
		try {
			String id = ready(5);
			try (Socket socket = new Socket()) {
				socket.setReceiveBufferSize(4 * 1024);
				socket.connect(new InetSocketAddress("localhost", port));
				socket.setSoTimeout(10_000);
				socket.getOutputStream().write(("GET " + MediaApiTestSupport.MEDIA + "/" + id + "/content/full HTTP/1.1\r\n"
						+ "Host: localhost\r\nAuthorization: Bearer " + readers.get(5).secret() + "\r\n"
						+ CorrelationId.HEADER + ": " + correlationId + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
				socket.getOutputStream().flush();
				InputStream in = socket.getInputStream();
				String statusLine = readHead(in);
				assertTrue(statusLine.startsWith("HTTP/1.1 200"), statusLine);
				assertTrue(in.read() != -1, "at least one byte of the body arrived");
				// at once, well inside the 2 s no-progress timeout: the watchdog has not fired (SV-268 D-8)
				socket.setSoLinger(true, 0);
			}

			long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
			while (handlerEvents(logs, correlationId).isEmpty() && System.nanoTime() < deadline) {
				Thread.sleep(100);
			}
			assertEquals(1, store.served.size(), "one store stream was opened");
			assertTrue(store.served.get(0).closed(), "the store stream of the reset read was closed");

			for (int n = 0; n < 6; n++) {
				stall(5);
			}
			awaitServingReads(7);

			List<ILoggingEvent> handler = handlerEvents(logs, correlationId);
			assertEquals(1, handler.size(), () -> describe(snapshot(logs)));
			assertEquals(Level.DEBUG, handler.get(0).getLevel(), () -> describe(handler));
			assertTrue(handler.get(0).getFormattedMessage().startsWith("Client abandoned the request in survey: "),
					() -> describe(handler));
			assertTrue(handler.get(0).getFormattedMessage().endsWith(" (correlationId=" + correlationId + ")"),
					() -> describe(handler));
			assertNull(handler.get(0).getThrowableProxy(), () -> describe(handler));
			List<ILoggingEvent> loud = snapshot(logs).stream()
					.filter(event -> event.getLevel().isGreaterOrEqual(Level.WARN))
					.filter(event -> correlationId.equals(event.getMDCPropertyMap().get(CorrelationId.MDC_KEY)))
					.toList();
			assertTrue(loud.isEmpty(), () -> "WARN or above for the reset request: " + describe(loud));
			List<ILoggingEvent> anonymousErrors = anonymousErrors(snapshot(logs), handler.get(0).getThreadName());
			assertTrue(anonymousErrors.isEmpty(), () -> "ERROR without a correlation id: " + describe(anonymousErrors));
		} finally {
			root.detachAppender(logs);
			handlerLogger.setLevel(handlerLevel);
		}
	}

	/** SV-356: a line counts by the server it came from; the numbers of two servers may start alike (1 and 11). */
	@Test
	void anonymousErrors_onlyThoseOfTheServerOfTheRequest() throws Exception {
		Logger logger = (Logger) LoggerFactory.getLogger(MediaReadSlotsHttpStackPostgresTest.class.getName() + ".own");
		ListAppender<ILoggingEvent> logs = new CapturedLogs();
		logs.start();
		logger.setAdditive(false);
		logger.addAppender(logs);
		try {
			for (String name : List.of("http-nio-auto-1-exec-9", "http-nio-auto-11-exec-1", "http-nio-auto-2-exec-9",
					"media-1", "http-nio-auto-1-Poller")) {
				Thread thread = new Thread(() -> logger.error("An error without a correlation id."), name);
				thread.start();
				thread.join();
			}

			assertEquals(List.of("http-nio-auto-1-exec-9", "http-nio-auto-1-Poller"), anonymousErrors(snapshot(logs),
					"http-nio-auto-1-exec-3").stream().map(ILoggingEvent::getThreadName).toList());
		} finally {
			logger.detachAppender(logs);
			logger.setAdditive(true);
		}
	}

	// ==================== helpers ====================

	/** Reads the status line and the headers of an answer; returns the status line. */
	private static String readHead(InputStream in) throws IOException {
		StringBuilder head = new StringBuilder();
		for (int next = in.read(); next != -1; next = in.read()) {
			head.append((char) next);
			if (head.length() >= 4 && head.substring(head.length() - 4).equals("\r\n\r\n")) {
				break;
			}
		}
		int end = head.indexOf("\r\n");
		return end < 0 ? head.toString() : head.substring(0, end);
	}

	/** Logback reads the thread name and the MDC of an event when asked first: here on the thread that logs, not later. */
	private static final class CapturedLogs extends ListAppender<ILoggingEvent> {
		@Override
		protected void append(ILoggingEvent event) {
			event.prepareForDeferredProcessing();
			super.append(event);
		}
	}

	/** The appender is filled by the server's threads; a copy taken under its lock (AppenderBase.doAppend). */
	private static List<ILoggingEvent> snapshot(ListAppender<ILoggingEvent> logs) {
		synchronized (logs) {
			return new ArrayList<>(logs.list);
		}
	}

	private static List<ILoggingEvent> handlerEvents(ListAppender<ILoggingEvent> logs, String correlationId) {
		return snapshot(logs).stream()
				.filter(event -> event.getLoggerName().equals(SurveyExceptionHandler.class.getName()))
				.filter(event -> correlationId.equals(event.getMDCPropertyMap().get(CorrelationId.MDC_KEY)))
				.toList();
	}

	/**
	 * The ERROR lines without a correlation id that the server of {@code requestThread} wrote. The root logger also gets
	 * the lines of the other contexts the test JVM keeps, whose jobs go on (SV-356). Tomcat numbers the servers of one
	 * JVM in the names of their threads: {@code http-nio-auto-3-exec-1}.
	 */
	private static List<ILoggingEvent> anonymousErrors(List<ILoggingEvent> events, String requestThread) {
		int pool = requestThread.indexOf("-exec-");
		assertTrue(pool > 0, "a request thread of Tomcat: " + requestThread);
		String server = requestThread.substring(0, pool + 1);
		return events.stream()
				.filter(event -> event.getLevel().isGreaterOrEqual(Level.ERROR))
				.filter(event -> event.getMDCPropertyMap().get(CorrelationId.MDC_KEY) == null)
				.filter(event -> event.getThreadName().startsWith(server))
				.toList();
	}

	private static String describe(List<ILoggingEvent> events) {
		StringBuilder text = new StringBuilder();
		for (ILoggingEvent event : events) {
			text.append("\n  ").append(event.getLevel()).append(' ').append(event.getLoggerName()).append(" [")
					.append(event.getThreadName()).append("] ").append(event.getFormattedMessage())
					.append(event.getThrowableProxy() == null ? "" : " / " + event.getThrowableProxy().getClassName());
		}
		return text.toString();
	}

	private String ready(int user) {
		return media.readyWithVariants(store, readerChecklists.get(user), readers.get(user).userId(), BIG_FULL, PREVIEW,
				THUMBNAIL);
	}

	/** A FULL read of a new photo of the user that reads nothing, so the server blocks while writing. */
	private void stall(int user) throws Exception {
		String id = ready(user);
		Socket socket = new Socket();
		socket.setReceiveBufferSize(4 * 1024);
		socket.connect(new InetSocketAddress("localhost", port));
		open.add(socket);
		socket.getOutputStream().write(("GET " + MediaApiTestSupport.MEDIA + "/" + id + "/content/full HTTP/1.1\r\n"
				+ "Host: localhost\r\nAuthorization: Bearer " + readers.get(user).secret() + "\r\n\r\n")
				.getBytes(StandardCharsets.US_ASCII));
		socket.getOutputStream().flush();
	}

	private void awaitServingReads(int expected) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
		while (store.servingReads.get() < expected && System.nanoTime() < deadline) {
			Thread.sleep(50);
		}
		assertEquals(expected, store.servingReads.get());
	}

	/** That many store streams were opened, and the watchdog (no progress, or the deadline) ended every one. */
	private void awaitStoreStreamsEnded(int expected) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
		while (endedStoreStreams() < expected && System.nanoTime() < deadline) {
			Thread.sleep(50);
		}
		assertEquals(expected, store.served.size(), "store streams opened");
		assertEquals(expected, endedStoreStreams(), "store streams ended while their client reads nothing");
	}

	private long endedStoreStreams() {
		return store.served.stream().filter(MediaTestStore.ServedStream::closed).count();
	}

	/** The request threads of the closed readers gave their slots back, so the next test starts with all of them. */
	private void awaitEverySlotFree() throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
		while (!everySlotFree()) {
			assertTrue(System.nanoTime() < deadline, "a read of a closed client still holds its slot after 30 s");
			Thread.sleep(20);
		}
	}

	/** Takes and returns the 32 slots of the instance, at most 6 per reader. */
	private boolean everySlotFree() {
		List<MediaReadSlots.Lease> taken = new ArrayList<>();
		try {
			for (int n = 0; n < 32; n++) {
				taken.add(slots.acquire(readers.get(n / 6).userId()));
			}
			return true;
		} catch (MediaRateLimitedException | MediaServerBusyException e) {
			return false;
		} finally {
			taken.forEach(MediaReadSlots.Lease::close);
		}
	}

	private Map<String, String> rawGet(TestUser caller, String id, boolean ignored) throws Exception {
		try (Socket socket = new Socket("localhost", port)) {
			socket.setSoTimeout(5_000);
			socket.getOutputStream().write(("GET " + MediaApiTestSupport.MEDIA + "/" + id + "/content/full HTTP/1.1\r\n"
					+ "Host: localhost\r\nAuthorization: Bearer " + caller.secret() + "\r\n\r\n")
					.getBytes(StandardCharsets.US_ASCII));
			InputStream in = socket.getInputStream();
			Map<String, String> head = new LinkedHashMap<>();
			StringBuilder line = new StringBuilder();
			int previous = -1;
			for (int next = in.read(); next != -1; next = in.read()) {
				if (next == '\n' && previous == '\r') {
					String text = line.substring(0, line.length() - 1);
					line.setLength(0);
					if (text.isEmpty()) {
						break;
					}
					if (head.isEmpty()) {
						head.put(":status", text.split(" ")[1]);
					} else {
						int colon = text.indexOf(':');
						head.put(text.substring(0, colon).trim().toLowerCase(Locale.ROOT), text.substring(colon + 1)
								.trim());
					}
				} else {
					line.append((char) next);
				}
				previous = next;
			}
			return head;
		}
	}
}
