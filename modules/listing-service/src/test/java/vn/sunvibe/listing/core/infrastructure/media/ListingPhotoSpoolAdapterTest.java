package vn.sunvibe.listing.core.infrastructure.media;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.sunvibe.listing.core.application.exception.PhotoRequestMalformedException;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoBodySpoolPort.SpooledBody;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The private spool of raw listing photo bodies (listing-publish E06-S11 spec 5.6, E06S11-P15): an owner-only directory
 * per start under the configured one, a random file name per body, the bytes counted and hashed while they are written,
 * and no file left after a body is closed or refused. A start sweeps what stopped instances left and never the bodies of
 * a running one. Time moves only through the clock the test gives; nothing sleeps.
 */
class ListingPhotoSpoolAdapterTest {

    private static final byte[] BYTES = "raw photo bytes".getBytes(StandardCharsets.UTF_8);
    private static final Instant START = Instant.parse("2026-12-21T03:00:00Z");

    @TempDir
    Path temp;

    private final List<ListingPhotoSpoolAdapter> started = new ArrayList<>();
    private Instant now = START;

    @AfterEach
    void stopAll() {
        started.forEach(ListingPhotoSpoolAdapter::stop);
    }

    @Test
    void write_bodyAtLength_digestAndFileDeleted() throws Exception {
        ListingPhotoSpoolAdapter spool = start();

        try (SpooledBody body = spool.receive(new ByteArrayInputStream(BYTES), BYTES.length, inTenMinutes())) {
            assertEquals(1, files().size());
            assertEquals(sha256(BYTES), body.sha256Hex());
            assertEquals(BYTES.length, body.length());
            try (InputStream in = body.open()) {
                assertArrayEquals(BYTES, in.readAllBytes());
            }
            assertFalse(body.toString().contains(files().getFirst().getFileName().toString()), "no path printed");
        }

        assertEquals(List.of(), files());
    }

    @Test
    void write_longerOrShorterBody_refused() throws Exception {
        ListingPhotoSpoolAdapter spool = start();

        for (long declared : new long[] {BYTES.length - 1L, BYTES.length + 1L}) {
            assertBodyRefused(() -> spool.receive(new ByteArrayInputStream(BYTES), declared, inTenMinutes()));
        }

        assertEquals(List.of(), files());
    }

    @Test
    void write_idleOrDeadline_refusedAndDeleted() throws Exception {
        ListingPhotoSpoolAdapter spool = start();
        InputStream slow = new FilterInputStream(new ByteArrayInputStream(BYTES)) {
            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                now = now.plus(Duration.ofMinutes(5));
                return super.read(buffer, offset, 1);
            }
        };
        assertBodyRefused(() -> spool.receive(slow, BYTES.length, inTenMinutes()));
        assertEquals(START.plus(Duration.ofMinutes(10)), now, "read until the deadline, not after it");
        assertEquals(List.of(), files());

        InputStream idle = new FilterInputStream(new ByteArrayInputStream(BYTES)) {
            private boolean first = true;

            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                if (first) {
                    first = false;
                    return super.read(buffer, offset, 1);
                }
                throw new SocketTimeoutException("Read timed out");
            }
        };
        assertBodyRefused(() -> spool.receive(idle, BYTES.length, inTenMinutes()));
        assertEquals(List.of(), files());
    }

    /** A body that arrives whole exactly when the deadline passes is in time: the deadline ends reads, not the write. */
    @Test
    void write_lastByteAtDeadline_kept() throws Exception {
        ListingPhotoSpoolAdapter spool = start();
        InputStream atOnce = new FilterInputStream(new ByteArrayInputStream(BYTES)) {
            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                now = START.plus(Duration.ofMinutes(10));
                return super.read(buffer, offset, length);
            }
        };

        try (SpooledBody body = spool.receive(atOnce, BYTES.length, inTenMinutes())) {
            assertEquals(sha256(BYTES), body.sha256Hex());
        }
    }

    @Test
    void write_fileNames_random() throws Exception {
        ListingPhotoSpoolAdapter spool = start();

        try (SpooledBody first = spool.receive(new ByteArrayInputStream(BYTES), BYTES.length, inTenMinutes());
             SpooledBody second = spool.receive(new ByteArrayInputStream(BYTES), BYTES.length, inTenMinutes())) {
            assertEquals(first.sha256Hex(), second.sha256Hex());
            assertEquals(2, files().size());
            assertNotEquals(files().get(0).getFileName(), files().get(1).getFileName());
        }
    }

    @Test
    void start_directories_ownerOnly() throws Exception {
        start();

        List<Path> directories = new ArrayList<>(List.of(root()));
        directories.addAll(instances());
        assertEquals(2, directories.size());
        for (Path directory : directories) {
            if (Files.getFileAttributeView(directory, PosixFileAttributeView.class) != null) {
                assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(directory)));
            } else {
                AclFileAttributeView acl = Files.getFileAttributeView(directory, AclFileAttributeView.class);
                List<AclEntry> entries = acl.getAcl();
                assertEquals(1, entries.size(), entries.toString());
                assertEquals(acl.getOwner(), entries.getFirst().principal());
            }
        }
    }

    @Test
    void start_leftoverFiles_deleted() throws Exception {
        ListingPhotoSpoolAdapter crashed = start();
        crashed.receive(new ByteArrayInputStream(BYTES), BYTES.length, inTenMinutes());
        Path left = instances().getFirst();
        crashed.stop();
        assertEquals(1, files().size());

        start();

        assertFalse(Files.exists(left), "a stopped instance's directory goes with its bodies");
        assertEquals(1, instances().size());
        assertEquals(List.of(), files());
    }

    @Test
    void start_secondInstanceRunning_itsBodiesKept() throws Exception {
        ListingPhotoSpoolAdapter first = start();

        try (SpooledBody body = first.receive(new ByteArrayInputStream(BYTES), BYTES.length, inTenMinutes())) {
            start();

            assertEquals(2, instances().size());
            try (InputStream in = body.open()) {
                assertArrayEquals(BYTES, in.readAllBytes());
            }
        }
        try (SpooledBody next = first.receive(new ByteArrayInputStream(BYTES), BYTES.length, inTenMinutes())) {
            assertEquals(BYTES.length, next.length(), "the first instance goes on");
        }
    }

    @Test
    void start_noSpoolDir_preparesNothing() throws Exception {
        ListingPhotoSpoolAdapter spool = new ListingPhotoSpoolAdapter(null, () -> now);
        spool.start();

        try (Stream<Path> listed = Files.list(temp)) {
            assertEquals(0, listed.count());
        }
        assertThrows(IllegalStateException.class,
                () -> spool.receive(new ByteArrayInputStream(BYTES), BYTES.length, inTenMinutes()));
        spool.stop();
    }

    private ListingPhotoSpoolAdapter start() {
        ListingPhotoSpoolAdapter spool = new ListingPhotoSpoolAdapter(root(), () -> now);
        spool.start();
        started.add(spool);
        return spool;
    }

    private Path root() {
        return temp.resolve("spool");
    }

    private Instant inTenMinutes() {
        return START.plus(Duration.ofMinutes(10));
    }

    private static void assertBodyRefused(org.junit.jupiter.api.function.Executable receive) {
        PhotoRequestMalformedException refused = assertThrows(PhotoRequestMalformedException.class, receive);
        assertEquals("body", refused.getField());
        assertFalse(refused.isUnsupportedMediaType());
    }

    private List<Path> instances() throws IOException {
        try (Stream<Path> listed = Files.list(root())) {
            return listed.filter(Files::isDirectory).sorted().toList();
        }
    }

    /** Every body file of every instance; the lock files are not bodies. */
    private List<Path> files() throws IOException {
        List<Path> found = new ArrayList<>();
        for (Path instance : instances()) {
            try (Stream<Path> listed = Files.list(instance)) {
                listed.filter(path -> path.getFileName().toString().startsWith("body-")).forEach(found::add);
            }
        }
        assertTrue(Files.isDirectory(root()));
        return found;
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
