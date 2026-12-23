package vn.sunvibe.listing.core.infrastructure.media;

import com.github.f4b6a3.ulid.UlidCreator;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.sunvibe.listing.core.application.exception.PhotoRequestMalformedException;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoBodySpoolPort;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryFlag;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.InstantSource;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@link PhotoBodySpoolPort} on the instance's disk (listing-publish E06-S11 spec 5.6, E06S11-P15): each start takes a
 * new owner-only directory with a random name under the configured one (0700, or an owner-only ACL where POSIX
 * permissions do not exist, as on a Windows dev machine) and holds the lock file in it while it runs. At start-up it
 * deletes the directories whose lock is free, left by a stopped or crashed instance, and never those of a running one.
 * Without a configured directory (uploads off) nothing is prepared.
 */
public class ListingPhotoSpoolAdapter implements PhotoBodySpoolPort {

    private static final Logger log = LoggerFactory.getLogger(ListingPhotoSpoolAdapter.class);
    private static final int BUFFER = 64 * 1024;
    /** Its own name, so another spool on the same folder never takes these directories for its own. */
    private static final String LOCK = ".listing-photo-lock";
    private static final int START_ATTEMPTS = 3;
    /**
     * The lock files held in this JVM. On Linux closing any channel of a file releases every lock the process holds
     * on it, so a lock held here is never opened a second time (several application contexts in one test JVM).
     */
    private static final Set<Path> HELD = ConcurrentHashMap.newKeySet();

    private final Path rootOrNull;
    private final InstantSource clock;
    private Path directory;
    private FileChannel lockChannel;
    private FileLock lock;

    public ListingPhotoSpoolAdapter(Path spoolDirOrNull, InstantSource clock) {
        this.rootOrNull = spoolDirOrNull;
        this.clock = clock;
    }

    /** Takes this start's directory and its lock, then sweeps what stopped instances left. */
    @PostConstruct
    public synchronized void start() {
        if (rootOrNull == null) {
            return;
        }
        try {
            Files.createDirectories(rootOrNull);
            restrictToOwner(rootOrNull);
            for (int attempt = 1; !takeDirectory(); attempt++) {
                if (attempt == START_ATTEMPTS) {
                    throw new IllegalStateException("The listing photo spool directory cannot be locked.");
                }
            }
            sweepStoppedInstances();
        } catch (IOException e) {
            // a failed start runs no @PreDestroy: give the lock back here
            stop();
            throw new UncheckedIOException("The listing photo spool directory cannot be prepared.", e);
        }
    }

    /** Releases this start's lock; its directory is swept at the next start of any instance. */
    @PreDestroy
    public synchronized void stop() {
        try {
            if (lock != null) {
                lock.release();
            }
            if (lockChannel != null) {
                lockChannel.close();
            }
        } catch (IOException e) {
            log.warn("The listing photo spool lock could not be released");
        } finally {
            if (directory != null) {
                HELD.remove(lockFile(directory));
            }
            lock = null;
            lockChannel = null;
            directory = null;
        }
    }

    /**
     * A new directory with its lock held; false when a sweep of another instance came between the creation of the lock
     * file and its lock, which took both away: the next name is another one.
     */
    private boolean takeDirectory() throws IOException {
        Path taken = rootOrNull.resolve(UlidCreator.getMonotonicUlid().toString());
        Files.createDirectory(taken);
        restrictToOwner(taken);
        Path lockFile = lockFile(taken);
        HELD.add(lockFile);
        FileChannel channel = null;
        FileLock held = null;
        try {
            channel = FileChannel.open(lockFile, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            held = tryLock(channel);
            if (held == null || !Files.isRegularFile(lockFile)) {
                return false;
            }
            directory = taken;
            lockChannel = channel;
            lock = held;
            return true;
        } finally {
            if (directory == null) {
                HELD.remove(lockFile);
                if (channel != null) {
                    channel.close();
                }
            }
        }
    }

    private void sweepStoppedInstances() throws IOException {
        try (DirectoryStream<Path> instances = Files.newDirectoryStream(rootOrNull,
                path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))) {
            for (Path other : instances) {
                Path otherLock = lockFile(other);
                if (HELD.contains(otherLock) || !Files.isRegularFile(otherLock)) {
                    // this start, one running in this JVM, or one still creating its directory (no lock file yet)
                    continue;
                }
                try {
                    sweepStopped(other, otherLock);
                } catch (IOException e) {
                    // another instance may sweep the same directory at the same time: this start goes on
                    log.warn("A listing photo spool directory of another instance could not be swept");
                }
            }
        }
    }

    /** The directory of an instance whose lock is free: its bodies and its lock file go while the lock is held. */
    private static void sweepStopped(Path other, Path otherLock) throws IOException {
        try (FileChannel channel = FileChannel.open(otherLock, StandardOpenOption.WRITE)) {
            FileLock free = tryLock(channel);
            if (free == null) {
                return;
            }
            try {
                deleteBodies(other);
                Files.deleteIfExists(otherLock);
            } finally {
                free.release();
            }
        }
        Files.deleteIfExists(other);
    }

    /** Every body file of one instance's directory; its lock file stays. */
    private static void deleteBodies(Path instanceDirectory) throws IOException {
        try (DirectoryStream<Path> left = Files.newDirectoryStream(instanceDirectory, Files::isRegularFile)) {
            for (Path file : left) {
                if (!file.getFileName().toString().equals(LOCK)) {
                    Files.deleteIfExists(file);
                }
            }
        }
    }

    private static Path lockFile(Path instanceDirectory) {
        return instanceDirectory.resolve(LOCK).toAbsolutePath().normalize();
    }

    /** The lock, or null when another holds it. */
    private static FileLock tryLock(FileChannel channel) throws IOException {
        try {
            return channel.tryLock();
        } catch (OverlappingFileLockException e) {
            return null;
        }
    }

    @Override
    public SpooledBody receive(InputStream body, long length, Instant deadline) {
        Path file = newFile();
        boolean kept = false;
        try {
            String sha256;
            try (OutputStream out = Files.newOutputStream(file, StandardOpenOption.CREATE_NEW)) {
                sha256 = copy(body, length, deadline, out);
            }
            kept = true;
            return new SpooledFile(file, sha256, length);
        } catch (IOException e) {
            // the disk, not the client: a failed read of the body is answered in copy
            throw new UncheckedIOException("A listing photo body cannot be spooled.", e);
        } finally {
            if (!kept) {
                deleteQuietly(file);
            }
        }
    }

    private synchronized Path newFile() {
        if (directory == null) {
            throw new IllegalStateException("the listing photo spool is not started");
        }
        return directory.resolve("body-" + UlidCreator.getMonotonicUlid() + ".part");
    }

    /** Copies exactly {@code length} bytes and answers their digest. */
    private String copy(InputStream body, long length, Instant deadline, OutputStream out) throws IOException {
        MessageDigest sha256 = sha256();
        byte[] buffer = new byte[BUFFER];
        long left = length;
        while (left > 0) {
            if (!clock.instant().isBefore(deadline)) {
                throw refused(null);
            }
            int read = read(body, buffer, (int) Math.min(buffer.length, left));
            if (read < 0) {
                throw refused(null);
            }
            sha256.update(buffer, 0, read);
            out.write(buffer, 0, read);
            left -= read;
        }
        if (read(body, buffer, 1) > 0) {
            throw refused(null);
        }
        return HexFormat.of().formatHex(sha256.digest());
    }

    /** One read of the client's body; the client stopped, or the container ended a read that waited too long. */
    private static int read(InputStream body, byte[] buffer, int atMost) {
        try {
            return body.read(buffer, 0, atMost);
        } catch (IOException e) {
            throw refused(e);
        }
    }

    private static PhotoRequestMalformedException refused(IOException causeOrNull) {
        PhotoRequestMalformedException refused = new PhotoRequestMalformedException("body", false);
        if (causeOrNull != null) {
            refused.initCause(causeOrNull);
        }
        return refused;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            // swept at a later start; no path in the log
            log.warn("A listing photo spool file could not be deleted");
        }
    }

    /** 0700, or an ACL with one entry for the owner. */
    private static void restrictToOwner(Path path) throws IOException {
        if (Files.getFileAttributeView(path, PosixFileAttributeView.class) != null) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwx------"));
            return;
        }
        AclFileAttributeView acl = Files.getFileAttributeView(path, AclFileAttributeView.class);
        if (acl != null) {
            AclEntry owner = AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(acl.getOwner())
                    .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                    .setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT)
                    .build();
            acl.setAcl(List.of(owner));
        }
    }

    /** A body in its spool file; closing deletes the file. */
    private record SpooledFile(Path file, String sha256Hex, long length) implements SpooledBody {

        @Override
        public InputStream open() {
            try {
                return Files.newInputStream(file);
            } catch (IOException e) {
                throw new UncheckedIOException("A spooled listing photo body cannot be read.", e);
            }
        }

        @Override
        public void close() {
            deleteQuietly(file);
        }

        /** The file path and the digest are not printed. */
        @Override
        public String toString() {
            return "SpooledFile[" + length + " bytes]";
        }
    }
}
