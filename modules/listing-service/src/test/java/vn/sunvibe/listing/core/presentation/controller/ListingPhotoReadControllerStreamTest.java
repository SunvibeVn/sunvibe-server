package vn.sunvibe.listing.core.presentation.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import vn.sunvibe.listing.core.application.query.PhotoReadView;
import vn.sunvibe.listing.core.application.shared.PhotoReadSlots;
import vn.sunvibe.listing.core.application.shared.external.media.OpenedPhotoVariant;
import vn.sunvibe.listing.core.presentation.exception.ListingExceptionHandler;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An image on its way to the client (ADR-011 decision 2; listing-publish E06-S13 spec 4.2, 5.6): a read that stands
 * still or lasts too long is ended wherever its thread is blocked, and only a client that went away is no error. In each
 * stop one of the two bounds is far away, so the other one alone can end the read.
 */
class ListingPhotoReadControllerStreamTest {

    private static final String PHOTO = "01JGPH0T0000000000000000A1";
    private static final Duration FAR = Duration.ofHours(1);
    private static final Duration NEAR = Duration.ofMillis(300);
    /** Ample for a stop after {@link #NEAR}. */
    private static final Duration STOPPED_WITHIN = Duration.ofSeconds(10);
    /** More than two pieces of a copy. */
    private static final byte[] IMAGE = image(150_000);

    private final AtomicInteger aborts = new AtomicInteger();
    private final AtomicInteger closes = new AtomicInteger();
    /** Falls when the store's stream is aborted or closed. */
    private final CountDownLatch ended = new CountDownLatch(1);
    private final ListingExceptionHandler handler = new ListingExceptionHandler();
    private final Logger logger = (Logger) LoggerFactory.getLogger(ListingExceptionHandler.class);
    private final ListAppender<ILoggingEvent> log = new ListAppender<>();

    @BeforeEach
    void captureLog() {
        log.start();
        logger.addAppender(log);
    }

    @AfterEach
    void releaseLog() {
        logger.detachAppender(log);
    }

    @Test
    void stream_wholeVariant_lengthAndBytes() throws Exception {
        ByteArrayOutputStream client = new ByteArrayOutputStream();

        try (PhotoReadView read = read(new ByteArrayInputStream(IMAGE), FAR, FAR)) {
            ListingPhotoReadController.stream(read, client);
            assertEquals(read.length(), client.size());
        }

        assertArrayEquals(IMAGE, client.toByteArray());
        assertEquals(0, aborts.get(), "a stream read to its end is only closed");
        assertEquals(1, closes.get());
    }

    /** The store sends nothing more. */
    @Test
    void stream_noProgress_abortedAndClosed() {
        assertStopped(new StandingStore(), OutputStream.nullOutputStream(), NEAR, FAR);
        assertEquals(1, aborts.get());
        assertEquals(1, closes.get());
    }

    @Test
    void stream_pastDeadline_aborted() {
        assertStopped(new StandingStore(), OutputStream.nullOutputStream(), FAR, NEAR);
        assertEquals(1, aborts.get());
        assertEquals(1, closes.get());
    }

    /** The write fails after the read was stopped: the server ended it, not the client. */
    @Test
    void stream_clientStandsStill_abortedOneErrorLine() throws Exception {
        OutputStream standingClient = new FailingClient() {
            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                awaitEnd();
                throw new IOException("Broken pipe");
            }
        };

        IOException stopped = assertStopped(new ByteArrayInputStream(IMAGE), standingClient, NEAR, FAR);

        assertEquals(1, aborts.get());
        assertOneErrorLine(stopped);
    }

    /** Spec 5.6, SV-268: the page was closed while its images came; the rest of the image is not read. */
    @Test
    void stream_clientGone_noErrorLine() throws Exception {
        OutputStream goneAtTheFirstWrite = new FailingClient() {
            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                throw new IOException("Broken pipe");
            }
        };
        OutputStream goneAtTheEnd = new FailingClient() {
            @Override
            public void flush() throws IOException {
                throw new IOException("Connection reset by peer");
            }
        };

        int gone = 0;
        for (OutputStream client : List.of(goneAtTheFirstWrite, goneAtTheEnd)) {
            IOException left = assertStopped(new ByteArrayInputStream(IMAGE), client, FAR, FAR);
            ResponseEntity<?> answer = handler.handleUnexpected(left);

            assertNull(answer.getBody(), "nobody reads an answer");
            assertEquals(++gone, aborts.get());
        }
        assertTrue(log.list.stream().noneMatch(line -> line.getLevel().isGreaterOrEqual(Level.WARN)),
                log.list.toString());
    }

    /** The store's connection may break with the words of a client that left. */
    @Test
    void stream_storeBreaks_oneErrorLineWithoutItsText() throws Exception {
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("Connection reset by peer");
            }
        };

        IOException failed = assertStopped(broken, OutputStream.nullOutputStream(), FAR, FAR);

        assertEquals("The read of listing photo " + PHOTO + " was stopped.", failed.getMessage());
        assertNull(failed.getCause());
        assertOneErrorLine(failed);
    }

    /** The read ends with an exception, in time; it is closed as the endpoint closes it. */
    private IOException assertStopped(InputStream content, OutputStream client, Duration noProgress, Duration untilEnd) {
        return assertTimeoutPreemptively(STOPPED_WITHIN, () -> {
            try (PhotoReadView read = read(content, noProgress, untilEnd)) {
                return assertThrows(IOException.class, () -> ListingPhotoReadController.stream(read, client));
            }
        });
    }

    private void assertOneErrorLine(IOException thrown) throws Exception {
        ResponseEntity<?> answer = handler.handleUnexpected(thrown);

        assertEquals(500, answer.getStatusCode().value());
        assertEquals(1, log.list.size(), log.list.toString());
        assertEquals(Level.ERROR, log.list.getFirst().getLevel());
        assertNull(log.list.getFirst().getThrowableProxy());
    }

    private PhotoReadView read(InputStream content, Duration noProgress, Duration untilEnd) {
        InputStream stored = new CountedStream(content);
        return new PhotoReadView(PHOTO, new OpenedPhotoVariant(stored, IMAGE.length, () -> {
            aborts.incrementAndGet();
            ended.countDown();
        }), noProgress, Instant.now().plus(untilEnd), new PhotoReadSlots().take("01SALE"));
    }

    private void awaitEnd() throws IOException {
        try {
            if (!ended.await(STOPPED_WITHIN.toSeconds() * 2, TimeUnit.SECONDS)) {
                throw new IllegalStateException("nobody ended the store's stream");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }

    private static byte[] image(int length) {
        byte[] bytes = new byte[length];
        new Random(13).nextBytes(bytes);
        return bytes;
    }

    /** Sends some bytes, then nothing until its stream is ended. */
    private final class StandingStore extends InputStream {

        private boolean begun;

        @Override
        public int read() throws IOException {
            throw new IOException("read in pieces only");
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (!begun) {
                begun = true;
                return Math.min(length, 100);
            }
            awaitEnd();
            throw new IOException("Stream closed");
        }
    }

    /** Takes everything but what a test makes it refuse. */
    private abstract static class FailingClient extends OutputStream {

        @Override
        public void write(int next) throws IOException {
            write(new byte[] {(byte) next}, 0, 1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
        }
    }

    private final class CountedStream extends FilterInputStream {

        private CountedStream(InputStream content) {
            super(content);
        }

        @Override
        public void close() throws IOException {
            closes.incrementAndGet();
            ended.countDown();
            super.close();
        }
    }
}
