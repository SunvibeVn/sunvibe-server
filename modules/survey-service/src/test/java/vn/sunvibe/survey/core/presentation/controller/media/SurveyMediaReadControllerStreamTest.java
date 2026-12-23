package vn.sunvibe.survey.core.presentation.controller.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.apache.catalina.connector.ClientAbortException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;

import vn.sunvibe.shared.logging.CorrelationId;
import vn.sunvibe.survey.core.application.query.media.MediaRead;
import vn.sunvibe.survey.core.presentation.exception.SurveyExceptionHandler;

/**
 * survey-media spec A-25: the read watchdog ends a content read's store stream at its deadline wherever the request
 * thread is blocked, in the store read or in the write to the client. The no-progress timeout is an hour here, so the
 * deadline is the only bound that can end these reads; the one test of the no-progress rule has it the other way round.
 */
class SurveyMediaReadControllerStreamTest {

	private static final Duration NO_PROGRESS = Duration.ofHours(1);
	private static final String CORRELATION_ID = "01J0000000000000000000TEST";

	private final SurveyExceptionHandler handler = new SurveyExceptionHandler();
	private final ExceptionHandlerMethodResolver resolver = new ExceptionHandlerMethodResolver(
			SurveyExceptionHandler.class);
	private final Logger logger = (Logger) LoggerFactory.getLogger(SurveyExceptionHandler.class);
	private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
	private Level loggerLevel;
	private final SurveyMediaReadController controller = new SurveyMediaReadController(null, null, Instant::now);

	@BeforeEach
	void captureHandlerLog() {
		MDC.put(CorrelationId.MDC_KEY, CORRELATION_ID);
		loggerLevel = logger.getLevel();
		logger.setLevel(Level.DEBUG);
		logs.start();
		logger.addAppender(logs);
	}

	@AfterEach
	void releaseHandlerLog() {
		logger.detachAppender(logs);
		logger.setLevel(loggerLevel);
		controller.stop();
		MDC.clear();
	}

	/** SV-268: the client closed the tab while the photo was written; the survey catch-all logs it at DEBUG only. */
	@Test
	void stream_clientAbortOnWrite_reachesTheCatchAllAndIsLoggedAtDebug() throws Exception {
		OutputStream closedClient = new OutputStream() {
			@Override
			public void write(int b) throws IOException {
				throw new ClientAbortException(new IOException("Broken pipe"));
			}

			@Override
			public void write(byte[] buffer, int offset, int length) throws IOException {
				write(0);
			}
		};
		MediaRead read = read(new ByteArrayInputStream(new byte[1024]), Instant.now().plusSeconds(60));

		IOException thrown = assertThrows(IOException.class, () -> controller.stream(read,
				closedClient));
		handle(thrown);

		assertEquals(1, logs.list.size(), () -> "log events: " + logs.list);
		assertEquals(Level.DEBUG, logs.list.get(0).getLevel());
	}

	@Test
	void stream_clientAbortOnFlush_reachesTheCatchAllAndIsLoggedAtDebug() throws Exception {
		OutputStream closedClient = new OutputStream() {
			@Override
			public void write(int b) {
			}

			@Override
			public void flush() throws IOException {
				throw new ClientAbortException(new IOException("Broken pipe"));
			}
		};
		MediaRead read = read(new ByteArrayInputStream(new byte[1024]), Instant.now().plusSeconds(60));

		IOException thrown = assertThrows(IOException.class, () -> controller.stream(read,
				closedClient));
		handle(thrown);

		assertEquals(1, logs.list.size(), () -> "log events: " + logs.list);
		assertEquals(Level.DEBUG, logs.list.get(0).getLevel());
	}

	/** Pin: a store read that fails with the text of a closed client is a server fault and stays an ERROR. */
	@Test
	void stream_storeReadConnectionReset_staysAnError() throws Exception {
		InputStream brokenStore = new InputStream() {
			@Override
			public int read() throws IOException {
				throw new IOException("Connection reset by peer");
			}
		};
		MediaRead read = read(brokenStore, Instant.now().plusSeconds(60));

		IOException thrown = assertThrows(IOException.class, () -> controller.stream(read,
				OutputStream.nullOutputStream()));
		handle(thrown);

		assertEquals(1, logs.list.size(), () -> "log events: " + logs.list);
		assertEquals(Level.ERROR, logs.list.get(0).getLevel());
	}

	/** Pin: the deadline ended the answer, not the client: an ERROR. */
	@Test
	void stream_deadlinePassed_staysAnError() throws Exception {
		MediaRead read = read(new ByteArrayInputStream(new byte[1024]), Instant.now().minusSeconds(1));

		IOException thrown = assertThrows(IOException.class, () -> controller.stream(read,
				OutputStream.nullOutputStream()));
		handle(thrown);

		assertEquals(1, logs.list.size(), () -> "log events: " + logs.list);
		assertEquals(Level.ERROR, logs.list.get(0).getLevel());
	}

	/**
	 * Pin (SV-268 U-11, D-8): a stalled client whose blocked write fails only after the watchdog ended the read is the
	 * slow-read case of spec A-25, a server stop; it stays an ERROR as before SV-268.
	 */
	@Test
	void stream_clientWriteBlockedUntilWatchdogThenAborted_staysAnError() throws Exception {
		CountDownLatch storeClosed = new CountDownLatch(1);
		InputStream content = new ByteArrayInputStream(new byte[1024 * 1024]) {
			@Override
			public void close() {
				storeClosed.countDown();
			}
		};
		OutputStream stalledClient = new OutputStream() {
			@Override
			public void write(int b) throws IOException {
				write(new byte[] {(byte) b}, 0, 1);
			}

			@Override
			public void write(byte[] buffer, int offset, int length) throws IOException {
				try {
					if (!storeClosed.await(5, TimeUnit.SECONDS)) {
						throw new IllegalStateException("the watchdog did not end the store stream");
					}
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException("interrupted", e);
				}
				// Tomcat's write timeout, or the reset of the client, after the watchdog fired
				throw new ClientAbortException(new SocketTimeoutException());
			}
		};
		MediaRead read = read(content, Instant.now().plusMillis(300));

		IOException thrown = assertTimeoutPreemptively(Duration.ofSeconds(10),
				() -> assertThrows(IOException.class, () -> controller.stream(read, stalledClient)));
		handle(thrown);

		assertEquals(1, logs.list.size(), () -> "log events: " + logs.list);
		assertEquals(Level.ERROR, logs.list.get(0).getLevel());
		assertTrue(logs.list.get(0).getFormattedMessage().startsWith("Unexpected error in survey: java.io.IOException"),
				logs.list.get(0).getFormattedMessage());
	}

	/**
	 * SV-268 follow-up (security review Minor 1, D-8): a write that fails because Tomcat's own write timeout ran out is
	 * a stalled client held by the server, not a client that left, even when the watchdog has not fired yet (a
	 * connection timeout set below the no-progress timeout). It stays an ERROR.
	 */
	@Test
	void stream_clientWriteTimesOutBeforeTheWatchdog_staysAnError() throws Exception {
		OutputStream timedOutClient = new OutputStream() {
			@Override
			public void write(int b) throws IOException {
				throw new ClientAbortException(new SocketTimeoutException());
			}

			@Override
			public void write(byte[] buffer, int offset, int length) throws IOException {
				write(0);
			}
		};
		MediaRead read = read(new ByteArrayInputStream(new byte[1024]), Instant.now().plusSeconds(60));

		IOException thrown = assertThrows(IOException.class, () -> controller.stream(read,
				timedOutClient));
		handle(thrown);

		assertEquals(1, logs.list.size(), () -> "log events: " + logs.list);
		assertEquals(Level.ERROR, logs.list.get(0).getLevel());
		assertTrue(logs.list.get(0).getFormattedMessage().startsWith("Unexpected error in survey: java.io.IOException"),
				logs.list.get(0).getFormattedMessage());
	}

	private void handle(Exception exception) throws Exception {
		Method method = resolver.resolveMethod(exception);
		try {
			method.invoke(handler, exception);
		} catch (InvocationTargetException e) {
			throw (Exception) e.getCause();
		}
	}

	@Test
	void stream_storeReadBlockedPastDeadline_watchdogEndsStoreStream() {
		CountDownLatch storeClosed = new CountDownLatch(1);
		InputStream blocked = new InputStream() {
			@Override
			public int read() throws IOException {
				return read(new byte[1], 0, 1);
			}

			@Override
			public int read(byte[] buffer, int offset, int length) throws IOException {
				try {
					storeClosed.await();
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				throw new IOException("The store stream is closed.");
			}

			@Override
			public void close() {
				storeClosed.countDown();
			}
		};
		MediaRead read = read(blocked, Instant.now().plusMillis(300));

		assertTimeoutPreemptively(Duration.ofSeconds(5),
				() -> assertThrows(IOException.class, () -> controller.stream(read,
						OutputStream.nullOutputStream())));
		assertEquals(0, storeClosed.getCount(), "the store stream was closed");
	}

	@Test
	void stream_clientWriteBlockedPastDeadline_storeStreamEndedWhileWriteBlocked() {
		CountDownLatch storeClosed = new CountDownLatch(1);
		InputStream content = new ByteArrayInputStream(new byte[1024 * 1024]) {
			@Override
			public void close() {
				storeClosed.countDown();
			}
		};
		// a client that reads nothing until the store stream has been ended (or gives up after 5 s)
		OutputStream slowClient = new OutputStream() {
			@Override
			public void write(int b) throws IOException {
				write(new byte[] {(byte) b}, 0, 1);
			}

			@Override
			public void write(byte[] buffer, int offset, int length) throws IOException {
				try {
					if (!storeClosed.await(5, TimeUnit.SECONDS)) {
						throw new IOException("The client went away.");
					}
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new IOException("Interrupted.", e);
				}
			}
		};
		MediaRead read = read(content, Instant.now().plusMillis(300));

		assertThrows(IOException.class, () -> controller.stream(read, slowClient));
		assertEquals(0, storeClosed.getCount(), "the watchdog ended the store stream while the write was blocked");
	}

	/** The no-progress rule alone: the deadline is an hour away, so nothing else can end this store stream. */
	@Test
	void stream_clientTakesNothingForTheNoProgressTimeout_storeStreamEndedLongBeforeTheDeadline() {
		CountDownLatch storeClosed = new CountDownLatch(1);
		InputStream content = new ByteArrayInputStream(new byte[1024 * 1024]) {
			@Override
			public void close() {
				storeClosed.countDown();
			}
		};
		OutputStream stalledClient = new OutputStream() {
			@Override
			public void write(int b) throws IOException {
				write(new byte[] {(byte) b}, 0, 1);
			}

			@Override
			public void write(byte[] buffer, int offset, int length) throws IOException {
				try {
					if (!storeClosed.await(10, TimeUnit.SECONDS)) {
						throw new IllegalStateException("the watchdog did not end the store stream");
					}
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException("interrupted", e);
				}
				throw new ClientAbortException(new SocketTimeoutException());
			}
		};
		MediaRead read = read(content, Duration.ofMillis(300), Instant.now().plus(Duration.ofHours(1)));

		assertThrows(IOException.class, () -> controller.stream(read, stalledClient));
		assertEquals(0, storeClosed.getCount(), "the watchdog ended the store stream");
	}

	/**
	 * SV-106 (MED-10): the deadline comes from the media clock, so that clock says how much time is left; a machine whose
	 * wall clock says otherwise, or is set forward during the read, ends nothing.
	 */
	@Test
	void stream_wallClockPastTheDeadlineOfTheMediaClock_wholePhotoSent() throws Exception {
		Instant start = Instant.parse("2026-11-02T03:00:00Z");
		Iterator<Instant> readings = List.of(start, start.plus(Duration.ofHours(2)), start.plus(Duration.ofHours(4)))
				.iterator();
		SurveyMediaReadController onItsOwnClock = new SurveyMediaReadController(null, null, readings::next);
		ByteArrayOutputStream client = new ByteArrayOutputStream();
		try {
			onItsOwnClock.stream(read(new ByteArrayInputStream(new byte[200 * 1024]), start.plusSeconds(60)), client);
		} finally {
			onItsOwnClock.stop();
		}

		assertEquals(200 * 1024, client.size());
	}

	/**
	 * SV-106, survey-media spec A-25: a read that ends on this thread (its deadline passed, or the viewer left) drops the
	 * store stream before the read is closed, so closing does not wait for the rest of the photo.
	 */
	@Test
	void stream_endsOnTheRequestThread_storeStreamAbortedBeforeItIsClosed() throws Exception {
		for (boolean viewerLeft : new boolean[] {false, true}) {
			List<String> events = new java.util.concurrent.CopyOnWriteArrayList<>();
			InputStream content = new ByteArrayInputStream(new byte[256 * 1024]) {
				@Override
				public void close() {
					events.add("close");
				}
			};
			MediaRead read = new MediaRead("01JDEADL1NE000000000000000", content, 256 * 1024, false, NO_PROGRESS,
					viewerLeft ? Instant.now().plusSeconds(60) : Instant.now().minusSeconds(1), () -> { },
					() -> events.add("abort"));
			OutputStream out = viewerLeft ? new OutputStream() {
				@Override
				public void write(int b) throws IOException {
					throw new IOException("Broken pipe");
				}

				@Override
				public void write(byte[] buffer, int offset, int length) throws IOException {
					throw new IOException("Broken pipe");
				}
			} : OutputStream.nullOutputStream();

			assertThrows(IOException.class, () -> controller.stream(read, out));
			read.close();

			assertEquals(List.of("abort", "close"), events, viewerLeft ? "the viewer left" : "the deadline passed");
		}
	}

	/** SV-106: a store client that fails with an unchecked exception ends the read the same way. */
	@Test
	void stream_storeFailsUnchecked_storeStreamAbortedBeforeItIsClosed() {
		List<String> events = new java.util.concurrent.CopyOnWriteArrayList<>();
		InputStream content = new InputStream() {
			@Override
			public int read() {
				throw new IllegalStateException("store client failed");
			}

			@Override
			public void close() {
				events.add("close");
			}
		};
		MediaRead read = new MediaRead("01JDEADL1NE000000000000000", content, 1024, false, NO_PROGRESS,
				Instant.now().plusSeconds(60), () -> { }, () -> events.add("abort"));

		assertThrows(IllegalStateException.class, () -> controller.stream(read, OutputStream.nullOutputStream()));
		read.close();

		assertEquals(List.of("abort", "close"), events);
	}

	/** SV-106 (MED-13): the watchdog thread belongs to the controller and ends with it. */
	@Test
	void stop_endsTheWatchdogThread() throws Exception {
		AtomicReference<Thread> watchdog = new AtomicReference<>();
		CountDownLatch storeClosed = new CountDownLatch(1);
		InputStream content = new ByteArrayInputStream(new byte[1024]) {
			@Override
			public void close() {
				watchdog.set(Thread.currentThread());
				storeClosed.countDown();
			}
		};
		OutputStream stalledClient = new OutputStream() {
			@Override
			public void write(int b) throws IOException {
				write(new byte[] {(byte) b}, 0, 1);
			}

			@Override
			public void write(byte[] buffer, int offset, int length) throws IOException {
				try {
					if (!storeClosed.await(10, TimeUnit.SECONDS)) {
						throw new IllegalStateException("the watchdog did not end the store stream");
					}
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				throw new IOException("The client went away.");
			}
		};
		assertThrows(IOException.class, () -> controller.stream(read(content, Instant.now().plusMillis(100)),
				stalledClient));
		assertTrue(watchdog.get().isAlive(), "it waits for the next read");

		controller.stop();

		watchdog.get().join(Duration.ofSeconds(5));
		assertFalse(watchdog.get().isAlive(), "the thread ended with its controller");
	}

	private static MediaRead read(InputStream content, Instant deadline) {
		return read(content, NO_PROGRESS, deadline);
	}

	private static MediaRead read(InputStream content, Duration noProgress, Instant deadline) {
		return new MediaRead("01JDEADL1NE000000000000000", content, 1024 * 1024, false, noProgress, deadline,
				() -> { }, () -> {
					try {
						content.close();
					} catch (IOException e) {
						throw new IllegalStateException(e);
					}
				});
	}
}
