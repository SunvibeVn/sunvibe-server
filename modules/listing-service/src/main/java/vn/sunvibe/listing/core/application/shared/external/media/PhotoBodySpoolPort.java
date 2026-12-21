package vn.sunvibe.listing.core.application.shared.external.media;

import java.io.InputStream;
import java.time.Instant;

/**
 * The private spool of raw photo bodies (listing-publish E06-S11 spec 5.6; ADR-011 decision 3): a body is counted and
 * hashed into an owner-only file with a random name while no transaction is open, and that file is deleted when the
 * body is closed or refused. The 60 seconds without a byte are the container's read timeout; the deadline of the whole
 * body is checked between reads.
 */
public interface PhotoBodySpoolPort {

    /**
     * Reads a body of exactly {@code length} bytes.
     *
     * @throws vn.sunvibe.listing.core.application.exception.PhotoRequestMalformedException on the field {@code body}
     *         when the body ends early or goes on, a read fails or the deadline passes; nothing is left behind
     */
    SpooledBody receive(InputStream body, long length, Instant deadline);

    /** A received body; closing it deletes its file. */
    interface SpooledBody extends AutoCloseable {

        /** The lower-case hex SHA-256 of the bytes. */
        String sha256Hex();

        long length();

        /** The bytes, for the one create-only write to the store. */
        InputStream open();

        @Override
        void close();
    }
}
