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
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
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
 * this server's fault. A body that could not be deleted is deleted by the clean-up that runs again and again while the
 * instance runs: this instance's bodies not in use, and the bodies older than 40 minutes of instances that have stopped,
 * so none waits for the next start; one file that cannot be deleted never keeps the others or stops a start. At
 * start-up a disk smaller than every body this instance may receive at once is warned about (SV-415); it never stops
 * the start.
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
     * The age after which the running clean-up takes a body of a stopped instance: receiving takes up to 11 minutes and
     * the clean-up comes every 5 by default, so such a body is gone within the hour of survey-media spec A-17 after
     * receipt.
     */
    private static final Duration STOPPED_BODY_AGE = Duration.ofMinutes(40);
    /**
     * The lock files held in this JVM. On Linux closing any channel of a file releases every lock the process holds
     * on it, so a lock held here is never opened a second time (several application contexts in one test JVM).
     */
    private static final Set<Path> HELD = ConcurrentHashMap.newKeySet();
    /**
     * How long a start waits for its lock: the clean-up of another instance holds a stopped directory's lock while it
     * deletes that directory's bodies, and the instance of that id may start meanwhile.
     */
    static final Duration LOCK_WAIT = Duration.ofSeconds(2);
    /** How many times a start makes its directory and lock file again when they went or changed under it. */
    private static final int REMAKE_LIMIT = 20;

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
            Path lockFile = lockFile(directory);
            // the clean-up of this JVM opens a lock file only under the same monitor, after it saw it is not held here
            synchronized (HELD) {
                if (!HELD.add(lockFile)) {
                    throw new IllegalStateException("Another running instance uses this media instance id.");
                }
            }
            try {
                lockOwnDirectory(lockFile);
            } catch (IOException | RuntimeException e) {
                HELD.remove(lockFile);
                throw e;
            }
            if (lock == null) {
                HELD.remove(lockFile);
                throw new IllegalStateException("Another running instance uses this media instance id.");
            }
            int kept = deleteBodies(directory, null) + sweepStoppedInstances(null) + sweepEarlierLayout();
            if (kept > 0) {
                log.warn("{} survey media spool files could not be deleted at start; the clean-up tries again", kept);
            }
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

    /** Releases this instance's lock; the clean-up of a running instance and the next start of any sweep its directory. */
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

    /**
     * The directories of instances whose lock is free: at start every body ({@code olderThan} null), the lock file and
     * the directory too; while running only the bodies older than {@code olderThan}. Returns how many stay.
     */
    private int sweepStoppedInstances(Instant olderThan) throws IOException {
        int kept = 0;
        try (DirectoryStream<Path> instances = Files.newDirectoryStream(root,
                path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))) {
            for (Path other : instances) {
                Path otherLock = lockFile(other);
                if (other.equals(directory) || !Files.isRegularFile(otherLock)) {
                    // this instance, or one still creating its directory (no lock file yet)
                    continue;
                }
                try {
                    kept += sweepStopped(other, otherLock, olderThan);
                } catch (IOException e) {
                    // another instance may sweep the same directory at the same time: go on with the next one
                    log.warn("A survey media spool directory of another instance could not be swept");
                }
            }
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
        return kept;
    }

    /**
     * One directory of an instance whose lock is free, swept while this holds that lock, so an instance that starts
     * with the same id waits for it ({@link #LOCK_WAIT}). At start-up, once every body is gone, the lock file goes too,
     * so an instance that starts with that id later locks a new file, and the empty directory goes last; a body left
     * keeps both for the clean-up. Never a directory whose lock is held, in this JVM or elsewhere.
     */
    private int sweepStopped(Path other, Path otherLock, Instant olderThan) throws IOException {
        int kept;
        // under the monitor of the starts of this JVM: closing a channel of a lock file this JVM holds would drop that
        // lock on Linux, so the check that it is not held here and the open of the file go together
        synchronized (HELD) {
            if (HELD.contains(otherLock)) {
                return 0;
            }
            boolean keyed = fileKey(root) != null;
            Object before = fileKey(otherLock);
            if (keyed && before == null) {
                return 0;
            }
            try (FileChannel channel = FileChannel.open(otherLock, StandardOpenOption.WRITE)) {
                FileLock free = stillAt(otherLock, before, keyed) ? tryLock(channel, otherLock) : null;
                if (free == null) {
                    return 0;
                }
                try {
                    if (!stillAt(otherLock, before, keyed)) {
                        // the file was deleted by another sweep and its instance may run again on a new one
                        return 0;
                    }
                    kept = deleteBodies(other, olderThan);
                    if (olderThan == null && kept == 0) {
                        Files.deleteIfExists(otherLock);
                    }
                } finally {
                    free.release();
                }
            }
        }
        if (olderThan == null && kept == 0) {
            try {
                Files.deleteIfExists(other);
            } catch (IOException e) {
                // an instance with this id started meanwhile; its own start swept the directory
            }
        }
        return kept;
    }

    /** Body files of the earlier layout, directly in the spool directory, older than an hour; how many stay. */
    private int sweepEarlierLayout() throws IOException {
        return deleteFiles(root, clock.now().minus(ABANDONED_AFTER), true);
    }

    /**
     * The bodies of one instance's directory: every file but the lock ({@code olderThan} null), or only the body files
     * older than it. A file that cannot be deleted is counted and the others still go. Returns how many stay.
     */
    private int deleteBodies(Path instanceDirectory, Instant olderThan) throws IOException {
        return deleteFiles(instanceDirectory, olderThan, olderThan != null);
    }

    private int deleteFiles(Path dir, Instant olderThan, boolean bodiesOnly) throws IOException {
        int kept = 0;
        try (DirectoryStream<Path> left = Files.newDirectoryStream(dir, Files::isRegularFile)) {
            for (Path file : left) {
                String name = file.getFileName().toString();
                if (name.equals(LOCK) || bodiesOnly && !name.startsWith(BODY_PREFIX)) {
                    continue;
                }
                try {
                    if (olderThan != null && !Files.getLastModifiedTime(file).toInstant().isBefore(olderThan)) {
                        continue;
                    }
                } catch (NoSuchFileException e) {
                    continue;
                } catch (IOException e) {
                    kept++;
                    continue;
                }
                if (!deleted(file)) {
                    kept++;
                }
            }
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
        return kept;
    }

    private static Path lockFile(Path instanceDirectory) {
        return instanceDirectory.resolve(LOCK).toAbsolutePath().normalize();
    }

    /**
     * Creates this instance's directory and takes the lock of its lock file, waiting up to {@link #LOCK_WAIT} while
     * another process holds it. The start-up sweep of another instance may delete that lock file under its lock and then
     * the empty directory: a lock won on a file that is no longer the one at the path guards nothing, so it is given
     * back and the directory and the file are made again, a bounded number of times. Only the time another process
     * holds the lock counts against the wait. Leaves {@link #lock} null when the lock is still held at the end, and
     * throws when the directory or the file could not be made, or the file did not stay the same.
     */
    private void lockOwnDirectory(Path lockFile) throws IOException {
        Long heldSince = null;
        int remade = 0;
        IOException failure = null;
        boolean keyed = fileKey(root) != null;
        while (true) {
            FileChannel channel = null;
            boolean again = false;
            failure = null;
            try {
                Files.createDirectories(directory);
                restrictToOwner(directory);
                Object before = fileKey(lockFile);
                channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                if (keyed && before == null) {
                    // made by this open: read what it is, then lock it
                    again = true;
                } else if (stillAt(lockFile, before, keyed)) {
                    FileLock won = tryLock(channel, lockFile);
                    if (won != null && stillAt(lockFile, before, keyed)) {
                        lockChannel = channel;
                        lock = won;
                        channel = null;
                        return;
                    }
                    if (won != null) {
                        won.release();
                        again = true;
                    }
                } else {
                    again = true;
                }
            } catch (NoSuchFileException | FileAlreadyExistsException e) {
                // a sweep deleted the directory or the file meanwhile: make them again; it also stays this way when the
                // path cannot become a directory, so only a few times
                again = true;
                failure = e;
            } finally {
                if (channel != null) {
                    channel.close();
                }
            }
            long pause;
            if (again) {
                // only time in which another process held the lock counts against the wait
                heldSince = null;
                if (++remade > REMAKE_LIMIT) {
                    if (failure != null) {
                        throw failure;
                    }
                    throw new IOException("The lock file of the survey media spool does not stay the same file.");
                }
                pause = failure == null ? 0 : 10;
            } else {
                long now = System.nanoTime();
                if (heldSince == null) {
                    heldSince = now;
                } else if (now - heldSince >= LOCK_WAIT.toNanos()) {
                    return;
                }
                pause = 50;
            }
            if (pause > 0) {
                try {
                    Thread.sleep(pause);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    /** The identity of the file (its inode, where the file system has one); null when it is gone or has none. */
    private static Object fileKey(Path file) {
        try {
            return Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).fileKey();
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Whether the file at the path is still the one read before; where files have no identity (Windows), whether one
     * is there at all.
     */
    private static boolean stillAt(Path file, Object before, boolean keyed) {
        return keyed ? before != null && before.equals(fileKey(file))
                : Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS);
    }

    /** The lock of this lock file, or null when another process holds it. Package-private so a test can step in. */
    FileLock tryLock(FileChannel channel, Path file) throws IOException {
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
     * Deletes left bodies (survey-media spec A-17: a body is gone within an hour of receipt): this instance's own that
     * are not in use, whatever their age, those older than {@link #STOPPED_BODY_AGE} in the directories of instances
     * whose lock is free, keeping their lock file and directory for the start-up sweep, and those of the earlier layout
     * older than an hour. A running instance's directory is never touched;
     * once this instance has stopped, its directory may be another's, so nothing is swept. Never throws: it runs on a
     * schedule.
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
        try {
            kept += sweepStoppedInstances(clock.now().minus(STOPPED_BODY_AGE)) + sweepEarlierLayout();
        } catch (IOException | RuntimeException e) {
            log.warn("The survey media spool directories of stopped instances could not be swept ({})",
                    e.getClass().getSimpleName());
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
