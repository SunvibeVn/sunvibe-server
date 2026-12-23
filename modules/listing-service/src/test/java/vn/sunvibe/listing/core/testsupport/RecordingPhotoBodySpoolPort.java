package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.application.exception.PhotoRequestMalformedException;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoBodySpoolPort;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * A spool in memory: it reads the real stream, refuses a body that is not exactly as long as declared, and records each
 * {@code receive}, its deadline and each {@code close} in the given call list.
 */
public class RecordingPhotoBodySpoolPort implements PhotoBodySpoolPort {

    private final List<String> calls;
    private final List<Instant> deadlines = new ArrayList<>();
    private int open;
    private int openStreams;

    public RecordingPhotoBodySpoolPort() {
        this(new ArrayList<>());
    }

    /** With a call list shared with other fakes, so a test sees the order across them. */
    public RecordingPhotoBodySpoolPort(List<String> calls) {
        this.calls = calls;
    }

    public List<String> calls() {
        return List.copyOf(calls);
    }

    /** The deadline of each body, in order. */
    public List<Instant> deadlines() {
        return List.copyOf(deadlines);
    }

    /** How many received bodies are not closed yet. */
    public int open() {
        return open;
    }

    /** How many streams of received bodies are not closed yet; a real one holds its file open. */
    public int openStreams() {
        return openStreams;
    }

    @Override
    public SpooledBody receive(InputStream body, long length, Instant deadline) {
        calls.add("spool.receive");
        deadlines.add(deadline);
        byte[] bytes;
        try {
            bytes = body.readNBytes(Math.toIntExact(length + 1));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (bytes.length != length) {
            throw new PhotoRequestMalformedException("body", false);
        }
        open++;
        return new InMemoryBody(bytes);
    }

    private final class InMemoryBody implements SpooledBody {

        private final byte[] bytes;
        private boolean closed;

        private InMemoryBody(byte[] bytes) {
            this.bytes = bytes;
        }

        @Override
        public String sha256Hex() {
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public long length() {
            return bytes.length;
        }

        @Override
        public InputStream open() {
            openStreams++;
            return new ByteArrayInputStream(bytes) {
                private boolean closed;

                @Override
                public void close() {
                    if (!closed) {
                        closed = true;
                        openStreams--;
                    }
                }
            };
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                open--;
                calls.add("spool.close");
            }
        }
    }
}
