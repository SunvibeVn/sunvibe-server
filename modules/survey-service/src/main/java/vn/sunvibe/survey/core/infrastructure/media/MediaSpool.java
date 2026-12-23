package vn.sunvibe.survey.core.infrastructure.media;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.github.f4b6a3.ulid.UlidCreator;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import vn.sunvibe.survey.core.application.exception.media.MediaBodyIncompleteException;
import vn.sunvibe.survey.core.application.exception.media.MediaSpoolUnavailableException;
import vn.sunvibe.survey.core.application.shared.media.MediaClock;
import vn.sunvibe.survey.core.application.shared.external.media.MediaBodySpool;
import vn.sunvibe.survey.core.domain.policy.media.MediaFileRules;
import vn.sunvibe.survey.core.infrastructure.config.MediaProperties;

/**
 * The private spool of raw photo bodies (survey-media spec 4.4 step 2, A-13, A-17; ADR-011 decision 3; plan PD-12): an
 * owner-only directory per instance under the configured spool directory (0700, or an owner-only ACL where POSIX
 * permissions are not available, as on a Windows dev machine), one file per body with a random name, deleted when the
 * body is closed or refused. Each instance holds a lock on its directory while it runs; at start-up it sweeps its own
 * directory and those of instances whose lock is free (stopped or crashed), never a running instance's bodies (code
 * review M8, SV-069). The bytes are counted and hashed while they are written; the total deadline is checked between
 * reads. A failed read of the request and a failed disk are told apart: the first is an incomplete body, the second is
 * this server's fault. A body that could not be deleted when its upload ended is deleted by the clean-up that runs again
 * and again while the instance runs, so it does not wait for the next start. At start-up a disk smaller than every body
 * this instance may receive at once is warned about (SV-415); it never stops the start.
 */
@Component
public class MediaSpool implements MediaBodySpool {

    private static final Logger log = LoggerFactory.getLogger(MediaSpool.class);
    private static final int BUFFER = 64 * 1024;
    private static final long MIB = 1024 * 1024;
    private static final String LOCK = ".lock";
    private static final String BODY_PREFIX = "body-";
    private static final Pattern INSTANCE_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    /** survey-media spec A-17: a body file is gone within an hour of receipt; older earlier-layout files are swept. */
    private static final Duration ABANDONED_AFTER = Duration.ofHours(1);
    /**
     * The lock files held in this JVM. On Linux closing any channel of a file releases every lock the process holds
     * on it, so a lock held here is never opened a second time (several application contexts in one test JVM).
     */
    private static final Set<Path> HELD = ConcurrentHashMap.newKeySet();

    private final Path root;
    private final Path directory;
    private final MediaClock clock;
    /** How many bodies this instance may keep at once; 0 when none can arrive (uploads off). */
    private final int bodiesAtOnce;
    /** The bodies being received or stored right now, from before the file exists until its delete was tried. */
    private final Set<Path> inUse = ConcurrentHashMap.newKeySet();
    private FileChannel lockChannel;
    private FileLock lock;

    @Autowired
    public MediaSpool(MediaProperties media, MediaClock clock) {
        this(Path.of(media.getSpoolDir()), media.getInstanceId(), clock,
                media.isUploadEnabled() ? media.getBodies().getPerInstance() : 0);
    }

    public MediaSpool(Path root, String instanceId, MediaClock clock) {
        this(root, instanceId, clock, 0);
    }

    private MediaSpool(Path root, String instanceId, MediaClock clock, int bodiesAtOnce) {
        if (instanceId == null || !INSTANCE_ID.matcher(instanceId).matches()) {
            throw new IllegalArgumentException("The media instance id is letters, digits, '-' or '_' (1 to 64).");
        }
        this.root = root;
        this.directory = root.resolve(instanceId);
        this.clock = clock;
        this.bodiesAtOnce = bodiesAtOnce;
    }

    /**
     * Creates the owner-only directories, takes this instance's lock and deletes what a crashed run left: in this
     * instance's directory, in the directories of instances that no longer run and, from the earlier layout, body
     * files directly in the spool directory older than an hour.
     */
    @PostConstruct
    public synchronized void start() {
        try {
            Files.createDirectories(root);
            restrictToOwner(root);
            Files.createDirectories(directory);
            restrictToOwner(directory);
            Path lockFile = lockFile(directory);
            if (!HELD.add(lockFile)) {
                throw new IllegalStateException("Another running instance uses this media instance id.");
            }
            lockChannel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            lock = tryLock(lockChannel);
            if (lock == null) {
                lockChannel.close();
                lockChannel = null;
                HELD.remove(lockFile);
                throw new IllegalStateException("Another running instance uses this media instance id.");
            }
            deleteBodies(directory);
            sweepStoppedInstances();
            sweepEarlierLayout();
            warnWhenDiskTooSmall();
        } catch (IOException e) {
            // a failed start runs no @PreDestroy: give the lock back here
            stop();
            throw new UncheckedIOException("The survey media spool directory cannot be prepared.", e);
        }
    }

    /**
     * One warning when the disk cannot hold every body this instance may receive at once: uploads would then answer 503
     * under load. Only the size of the disk is compared, not its free space or what other instances keep on it.
     */
    private void warnWhenDiskTooSmall() {
        long needed = bodiesAtOnce * MediaFileRules.MAX_FILE_BYTES;
        if (needed == 0) {
            return;
        }
        long size;
        try {
            size = diskBytes();
        } catch (IOException e) {
            // the message may name the path
            size = 0;
        }
        if (size <= 0) {
            // a tmpfs without a limit reports 0
            log.info("The size of the survey media spool disk is not known; {} bodies at once need {} MiB",
                    bodiesAtOnce, needed / MIB);
        } else if (size < needed) {
            log.warn("The survey media spool disk holds {} MiB, but {} bodies at once need {} MiB: enlarge the disk of "
                    + "app.survey.media.spool-dir or lower app.survey.media.bodies.per-instance", size / MIB,
                    bodiesAtOnce, needed / MIB);
        }
    }

    /** Releases this instance's lock; its directory is swept at the next start of any instance. */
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
            log.warn("The survey media spool lock could not be released");
        } finally {
            if (lock != null || lockChannel != null) {
                HELD.remove(lockFile(directory));
            }
            lock = null;
            lockChannel = null;
        }
    }

    private void sweepStoppedInstances() throws IOException {
        try (DirectoryStream<Path> instances = Files.newDirectoryStream(root,
                path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))) {
            for (Path other : instances) {
                Path otherLock = lockFile(other);
                if (other.equals(directory) || HELD.contains(otherLock) || !Files.isRegularFile(otherLock)) {
                    // this instance, one running in this JVM, or one still creating its directory (no lock file yet)
                    continue;
                }
                try {
                    sweepStopped(other, otherLock);
                } catch (IOException e) {
                    // another instance may sweep the same directory at the same time: this start goes on
                    log.warn("A survey media spool directory of another instance could not be swept");
                }
            }
        }
    }

    /**
     * The directory of an instance whose lock is free: its bodies and its lock file go while the lock is held, so an
     * instance that starts with the same id meanwhile locks a new file of its own; the empty directory goes last.
     */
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
        try {
            Files.deleteIfExists(other);
        } catch (IOException e) {
            // an instance with this id started meanwhile; its own start swept the directory
        }
    }

    private void sweepEarlierLayout() throws IOException {
        Instant before = clock.now().minus(ABANDONED_AFTER);
        try (DirectoryStream<Path> left = Files.newDirectoryStream(root, Files::isRegularFile)) {
            for (Path file : left) {
                if (Files.getLastModifiedTime(file).toInstant().isBefore(before)) {
                    Files.deleteIfExists(file);
                }
            }
        }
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

    /** The lock, or null when another process holds it. */
    private static FileLock tryLock(FileChannel channel) throws IOException {
        try {
            return channel.tryLock();
        } catch (OverlappingFileLockException e) {
            return null;
        }
    }

    @Override
    public SpooledBody receive(InputStream body, long length, Instant deadline) {
        Path file = null;
        try {
            file = directory.resolve(BODY_PREFIX + UlidCreator.getMonotonicUlid() + ".part");
            inUse.add(file);
            Files.createFile(file);
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[BUFFER];
            long left = length;
            try (OutputStream out = openForWrite(file)) {
                while (left > 0) {
                    if (!clock.now().isBefore(deadline)) {
                        throw new MediaBodyIncompleteException();
                    }
                    int read = readFromClient(body, buffer, (int) Math.min(buffer.length, left));
                    if (read < 0) {
                        throw new MediaBodyIncompleteException();
                    }
                    sha256.update(buffer, 0, read);
                    out.write(buffer, 0, read);
                    left -= read;
                }
            }
            Spooled spooled = new Spooled(file, HexFormat.of().formatHex(sha256.digest()), length);
            file = null;
            return spooled;
        } catch (IOException e) {
            // creating, writing or closing the file: the disk is full or broken, whatever the client did
            throw unavailable(e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        } finally {
            release(file);
        }
    }

    /** A failed read of the request is the client's: it stopped, or the read timed out. */
    private static int readFromClient(InputStream body, byte[] buffer, int count) {
        try {
            return body.read(buffer, 0, count);
        } catch (IOException e) {
            throw new MediaBodyIncompleteException();
        }
    }

    /** Logs why the disk failed; the message of a file system exception names the path, so only its reason is logged. */
    private static void logFailure(IOException e) {
        String reason = e instanceof FileSystemException file ? file.getReason() : e.getMessage();
        log.error("The survey media spool failed ({}: {})", e.getClass().getSimpleName(), reason);
    }

    private static MediaSpoolUnavailableException unavailable(IOException e) {
        logFailure(e);
        return new MediaSpoolUnavailableException();
    }

    /** The size of the disk that holds the bodies. Package-private so a test can choose it. */
    long diskBytes() throws IOException {
        return Files.getFileStore(directory).getTotalSpace();
    }

    /** The body file, for writing. Package-private so a test can make the disk fail. */
    OutputStream openForWrite(Path file) throws IOException {
        return Files.newOutputStream(file, StandardOpenOption.WRITE);
    }

    /** The body file, for reading. Package-private so a test can make the disk fail. */
    InputStream openForRead(Path file) throws IOException {
        return Files.newInputStream(file);
    }

    /** Deletes one body file. Package-private so a test can make it fail. */
    void delete(Path file) throws IOException {
        Files.deleteIfExists(file);
    }

    /**
     * Deletes the bodies of this instance whose own delete failed (survey-media spec A-17: a body is gone within an hour of
     * receipt). It skips every body in use, whatever its age, and never looks into another instance's directory; once
     * this instance has stopped, its directory may be another's, so nothing is swept. Never throws: it runs on a schedule.
     */
    public synchronized void sweepLeftBodies() {
        if (lock == null) {
            return;
        }
        int kept = 0;
        try (DirectoryStream<Path> bodies = Files.newDirectoryStream(directory, BODY_PREFIX + "*")) {
            for (Path file : bodies) {
                if (!inUse.contains(file) && !deleted(file)) {
                    kept++;
                }
            }
        } catch (IOException | DirectoryIteratorException e) {
            // no path in the log
            log.warn("The survey media spool directory could not be swept ({})", e.getClass().getSimpleName());
        }
        if (kept > 0) {
            log.warn("{} survey media spool files could still not be deleted", kept);
        }
    }

    private boolean deleted(Path file) {
        try {
            delete(file);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Ends the use of a body: its file is deleted now, or by the next clean-up. */
    private void release(Path file) {
        if (file == null) {
            return;
        }
        try {
            if (!deleted(file)) {
                // no path in the log
                log.warn("A survey media spool file could not be deleted; the next clean-up tries again");
            }
        } finally {
            inUse.remove(file);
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
                    .setFlags(java.nio.file.attribute.AclEntryFlag.FILE_INHERIT,
                            java.nio.file.attribute.AclEntryFlag.DIRECTORY_INHERIT)
                    .build();
            acl.setAcl(List.of(owner));
        }
    }

    /** A body in its spool file; closing deletes the file. */
    private final class Spooled implements SpooledBody {

        private final Path file;
        private final String sha256Hex;
        private final long length;
        private volatile boolean readFailed;

        Spooled(Path file, String sha256Hex, long length) {
            this.file = file;
            this.sha256Hex = sha256Hex;
            this.length = length;
        }

        @Override
        public String sha256Hex() {
            return sha256Hex;
        }

        @Override
        public long length() {
            return length;
        }

        @Override
        public InputStream open() {
            try {
                return new FilterInputStream(openForRead(file)) {
                    @Override
                    public int read() throws IOException {
                        try {
                            return super.read();
                        } catch (IOException e) {
                            throw failed(e);
                        }
                    }

                    @Override
                    public int read(byte[] buffer, int offset, int count) throws IOException {
                        try {
                            return super.read(buffer, offset, count);
                        } catch (IOException e) {
                            throw failed(e);
                        }
                    }
                };
            } catch (IOException e) {
                throw unavailable(e);
            }
        }

        private IOException failed(IOException e) {
            readFailed = true;
            logFailure(e);
            return e;
        }

        @Override
        public boolean readFailed() {
            return readFailed;
        }

        @Override
        public void close() {
            release(file);
        }

        /** The file path is private: ids only. */
        @Override
        public String toString() {
            return "SpooledBody[" + length + " bytes]";
        }
    }
}
