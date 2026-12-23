package vn.sunvibe.survey.core.infrastructure.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import vn.sunvibe.survey.core.application.exception.media.MediaBodyIncompleteException;
import vn.sunvibe.survey.core.application.exception.media.MediaSpoolUnavailableException;
import vn.sunvibe.survey.core.application.shared.external.media.MediaBodySpool.SpooledBody;
import vn.sunvibe.survey.core.domain.policy.media.MediaFileRules;
import vn.sunvibe.survey.core.infrastructure.config.MediaProperties;
import vn.sunvibe.survey.core.testsupport.InMemoryBodySpool;

/**
 * The private spool of raw bodies (survey-media spec 4.4 step 2, A-13, A-17; ADR-011 decision 3; plan PD-12): an
 * owner-only directory per instance (0700, or an owner-only ACL where POSIX permissions do not exist) under the
 * configured spool directory, random file names, each file deleted when its body is closed or refused, and leftovers
 * swept at start-up: this instance's own, and those of instances that no longer run (their lock is free). Instances
 * sharing the spool directory never delete each other's bodies (code review M8, SV-069).
 */
class MediaSpoolTest {

    private static final byte[] BYTES = "raw photo bytes".getBytes(StandardCharsets.UTF_8);
    private static final String A = "01JSPOOLA00000000000000001";
    private static final String B = "01JSPOOLB00000000000000002";

    @TempDir
    Path temp;

    private final Instant now = Instant.parse("2026-11-02T03:00:00Z");
    private final List<MediaSpool> started = new java.util.ArrayList<>();

    @AfterEach
    void stopAll() {
        started.forEach(MediaSpool::stop);
    }

    @Test
    void directories_ownerOnly_posixOrAcl() throws Exception {
        Path root = temp.resolve("spool");
        start(root, A);

        for (Path dir : List.of(root, root.resolve(A))) {
            assertTrue(Files.isDirectory(dir));
            if (Files.getFileAttributeView(dir, java.nio.file.attribute.PosixFileAttributeView.class) != null) {
                assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dir)));
            } else {
                AclFileAttributeView acl = Files.getFileAttributeView(dir, AclFileAttributeView.class);
                List<AclEntry> entries = acl.getAcl();
                assertEquals(1, entries.size(), entries.toString());
                assertEquals(acl.getOwner(), entries.get(0).principal());
            }
        }
    }

    @Test
    void files_deletedInFinallyAndSweptAtStart() throws Exception {
        Path root = temp.resolve("spool");
        Path own = root.resolve(A);
        Files.createDirectories(own);
        Files.writeString(own.resolve("body-left-by-a-crash.part"), "stale");
        MediaSpool spool = start(root, A);
        assertEquals(0, bodies(own), "swept at start-up");

        try (SpooledBody body = spool.receive(new ByteArrayInputStream(BYTES), BYTES.length,
                now.plusSeconds(600))) {
            assertEquals(1, bodies(own));
            assertEquals(InMemoryBodySpool.sha256(BYTES), body.sha256Hex());
            assertEquals(BYTES.length, body.length());
            try (InputStream in = body.open()) {
                assertEquals(new String(BYTES, StandardCharsets.UTF_8), new String(in.readAllBytes(),
                        StandardCharsets.UTF_8));
            }
        }
        assertEquals(0, bodies(own), "deleted when closed");

        assertThrows(MediaBodyIncompleteException.class, () -> spool.receive(new ByteArrayInputStream(new byte[3]),
                BYTES.length, now.plusSeconds(600)));
        assertEquals(0, bodies(own), "deleted when the body ended early");

        assertThrows(MediaBodyIncompleteException.class, () -> spool.receive(new ByteArrayInputStream(BYTES),
                BYTES.length, now.minusSeconds(1)));
        assertEquals(0, bodies(own), "deleted when the deadline passed");
    }

    /** SV-106, survey-media spec A-17: a body whose delete failed is deleted later, while the instance still runs. */
    @Test
    void sweepLeftBodies_deleteFailedWhenTheUploadEnded_goneAtTheNextSweepThatCan() throws Exception {
        Path root = temp.resolve("spool");
        Path own = root.resolve(A);
        AtomicBoolean diskRefuses = new AtomicBoolean(true);
        MediaSpool spool = startRefusingDeletes(root, diskRefuses);
        spool.receive(new ByteArrayInputStream(BYTES), BYTES.length, now.plusSeconds(600)).close();
        assertThrows(MediaBodyIncompleteException.class, () -> spool.receive(new ByteArrayInputStream(new byte[3]),
                BYTES.length, now.plusSeconds(600)));
        assertEquals(2, bodies(own), "one received and one refused body are left");

        ListAppender<ILoggingEvent> logs = capture();
        try {
            spool.sweepLeftBodies();
            assertEquals(2, bodies(own), "the disk still refuses");
            assertEquals(1, logs.list.size(), logs.list.toString());
            assertEquals(Level.WARN, logs.list.get(0).getLevel());
            assertFalse(logs.list.get(0).getFormattedMessage().contains("body-"), logs.list.toString());
            assertFalse(logs.list.get(0).getFormattedMessage().contains(A), logs.list.toString());

            diskRefuses.set(false);
            spool.sweepLeftBodies();
            assertEquals(0, bodies(own));
            assertEquals(1, logs.list.size(), "nothing to tell once they are gone: " + logs.list);
        } finally {
            ((Logger) LoggerFactory.getLogger(MediaSpool.class)).detachAppender(logs);
        }
    }

    /** SV-106: the sweep never takes the file of an upload that is received or stored right now, however old it is. */
    @Test
    void sweepLeftBodies_runningUploads_keepTheirFilesUntilTheyEnd() throws Exception {
        Path root = temp.resolve("spool");
        Path own = root.resolve(A);
        MediaSpool spool = start(root, A);
        AtomicInteger seenWhileReceiving = new AtomicInteger(-1);
        InputStream slowClient = new ByteArrayInputStream(BYTES) {
            @Override
            public synchronized int read(byte[] buffer, int offset, int count) {
                try {
                    age(own);
                    spool.sweepLeftBodies();
                    seenWhileReceiving.set((int) bodies(own));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return super.read(buffer, offset, count);
            }
        };

        try (SpooledBody body = spool.receive(slowClient, BYTES.length, now.plusSeconds(600))) {
            assertEquals(1, seenWhileReceiving.get(), "kept while it is received");
            age(own);
            spool.sweepLeftBodies();
            try (InputStream in = body.open()) {
                assertEquals(BYTES.length, in.readAllBytes().length, "kept while it is stored");
            }
        }
        assertEquals(0, bodies(own));
    }

    /** SV-106: only this instance's bodies: not another instance's, not the lock, and nothing once it has stopped. */
    @Test
    void sweepLeftBodies_otherInstancesLockAndStoppedInstance_untouched() throws Exception {
        Path root = temp.resolve("spool");
        MediaSpool spool = start(root, A);
        start(root, B);
        Path ownLeft = Files.writeString(root.resolve(A).resolve("body-left.part"), "left");
        Path othersLeft = Files.writeString(root.resolve(B).resolve("body-left.part"), "other");
        Path earlierLayout = Files.writeString(root.resolve("body-left.part"), "earlier");

        spool.sweepLeftBodies();

        assertFalse(Files.exists(ownLeft), "its own left body is swept");
        assertTrue(Files.exists(othersLeft));
        assertTrue(Files.exists(earlierLayout));
        assertTrue(Files.exists(root.resolve(A).resolve(".lock")));

        spool.stop();
        Files.writeString(ownLeft, "the next instance with this id");
        spool.sweepLeftBodies();
        assertTrue(Files.exists(ownLeft), "a stopped instance no longer owns the directory");
    }

    /**
     * SV-106, survey-media spec A-17: bodies left in the directory of an instance that has stopped are swept while this
     * instance runs, once they are older than 40 minutes (receiving takes up to 11 and the clean-up comes every 5, so
     * they are gone within the hour after receipt); the lock file and the directory stay for the start-up sweep.
     */
    @Test
    void sweepLeftBodies_stoppedInstance_bodiesOlderThan40MinutesGone_lockAndDirectoryKept() throws Exception {
        Path root = temp.resolve("spool");
        MediaSpool running = start(root, B);
        start(root, A).stop();
        Path stopped = root.resolve(A);
        Path old = Files.writeString(stopped.resolve("body-old.part"), "stale");
        Files.setLastModifiedTime(old, FileTime.from(now.minus(Duration.ofMinutes(41))));
        Path recent = Files.writeString(stopped.resolve("body-recent.part"), "recent");
        Files.setLastModifiedTime(recent, FileTime.from(now.minus(Duration.ofMinutes(39))));

        running.sweepLeftBodies();

        assertFalse(Files.exists(old), "older than 40 minutes: gone within the hour of spec A-17 after receipt");
        assertTrue(Files.exists(recent));
        assertTrue(Files.exists(stopped.resolve(".lock")));
    }

    /** SV-106: a body that cannot be deleted does not keep the others; the log names no path. */
    @Test
    void sweepLeftBodies_stoppedInstance_oneDeleteFails_theOthersGone() throws Exception {
        Path root = temp.resolve("spool");
        MediaSpool running = startRefusing(root, B, Set.of("body-2.part"));
        start(root, A).stop();
        Path stopped = root.resolve(A);
        for (int i = 1; i <= 3; i++) {
            Files.writeString(stopped.resolve("body-" + i + ".part"), "stale");
        }
        age(stopped);

        ListAppender<ILoggingEvent> logs = capture();
        try {
            running.sweepLeftBodies();
        } finally {
            ((Logger) LoggerFactory.getLogger(MediaSpool.class)).detachAppender(logs);
        }

        assertEquals(List.of("body-2.part"), bodyNames(stopped));
        assertEquals(1, logs.list.size(), logs.list.toString());
        assertEquals(Level.WARN, logs.list.get(0).getLevel());
        assertFalse(logs.list.get(0).getFormattedMessage().contains("body-"), logs.list.toString());
        assertFalse(logs.list.get(0).getFormattedMessage().contains(A), logs.list.toString());
    }

    /**
     * SV-106: with a fixed instance id, a left body that cannot be deleted at start does not stop the start or keep the
     * other bodies; the clean-up deletes it once the disk allows it.
     */
    @Test
    void start_ownLeftBodyCannotBeDeleted_startsAnyway_theOthersGone_sweptLater() throws Exception {
        Path root = temp.resolve("spool");
        start(root, A).stop();
        Path own = root.resolve(A);
        for (int i = 1; i <= 3; i++) {
            Files.writeString(own.resolve("body-" + i + ".part"), "stale");
        }
        Path earlier = Files.writeString(root.resolve("body-earlier.part"), "stale");
        Files.setLastModifiedTime(earlier, FileTime.from(now.minus(Duration.ofHours(2))));
        Set<String> refused = new java.util.HashSet<>(Set.of("body-2.part", "body-earlier.part"));

        MediaSpool spool = startRefusing(root, A, refused);

        assertEquals(List.of("body-2.part"), bodyNames(own));
        assertTrue(Files.exists(earlier));
        refused.clear();
        spool.sweepLeftBodies();
        assertEquals(0, bodies(own));
        assertFalse(Files.exists(earlier), "the earlier layout is swept again too");
    }

    /**
     * SV-106: the clean-up of another instance holds that directory's lock for a moment; an instance that starts with
     * that id meanwhile waits for it instead of failing.
     */
    @Test
    void start_lockHeldForAMomentElsewhere_waitsAndStarts() throws Exception {
        Path root = temp.resolve("spool");
        start(root, A).stop();
        java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(root.resolve(A).resolve(".lock"),
                java.nio.file.StandardOpenOption.WRITE);
        channel.lock();
        Thread releaser = new Thread(() -> {
            try {
                Thread.sleep(300);
                channel.close();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        releaser.start();
        try {
            start(root, A);
        } finally {
            releaser.join();
        }
    }

    /**
     * SV-106: the start-up sweep of another instance deletes a stopped directory's lock file under its lock, then the
     * empty directory. A start that won the lock of the deleted file gives it back and runs on a new lock file and
     * directory.
     */
    @Test
    void start_lockWonOnADeletedLockFile_runsOnANewLockFileAndDirectory() throws Exception {
        Path root = temp.resolve("spool");
        start(root, A).stop();
        Path dir = root.resolve(A);
        Path lockFile = dir.resolve(".lock");
        AtomicInteger calls = new AtomicInteger();
        MediaSpool spool = new MediaSpool(root, A, () -> now) {
            @Override
            java.nio.channels.FileLock tryLock(java.nio.channels.FileChannel channel, Path file) throws IOException {
                if (calls.incrementAndGet() == 1) {
                    Files.delete(file);
                    Files.delete(dir);
                }
                return super.tryLock(channel, file);
            }
        };
        spool.start();
        started.add(spool);

        assertTrue(Files.isRegularFile(lockFile), "a lock file exists");
        try (java.nio.channels.FileChannel probe = java.nio.channels.FileChannel.open(lockFile,
                java.nio.file.StandardOpenOption.WRITE)) {
            assertThrows(java.nio.channels.OverlappingFileLockException.class, probe::tryLock,
                    "the instance holds the lock of the file at the path");
        }
        spool.receive(new ByteArrayInputStream(BYTES), BYTES.length, now.plusSeconds(60)).close();
    }

    /**
     * SV-106: a pass that took longer than {@link MediaSpool#LOCK_WAIT} and has to be made again (here its lock file was
     * deleted meanwhile) is no sign that another instance holds the id: the start goes on.
     */
    @Test
    void start_slowPassMadeAgain_nobodyHoldsTheId_starts() throws Exception {
        Path root = temp.resolve("spool");
        start(root, A).stop();
        Path dir = root.resolve(A);
        AtomicInteger calls = new AtomicInteger();
        MediaSpool spool = new MediaSpool(root, A, () -> now) {
            @Override
            java.nio.channels.FileLock tryLock(java.nio.channels.FileChannel channel, Path file) throws IOException {
                if (calls.incrementAndGet() == 1) {
                    try {
                        Thread.sleep(MediaSpool.LOCK_WAIT.toMillis() + 200);
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                    Files.delete(file);
                    Files.delete(dir);
                }
                return super.tryLock(channel, file);
            }
        };

        spool.start();
        started.add(spool);

        assertTrue(Files.isRegularFile(dir.resolve(".lock")));
    }

    /**
     * SV-106: a lock file that goes or changes at every attempt ends the start as a spool that cannot be prepared, not
     * as an id in use.
     */
    @Test
    void start_lockFileChangesAtEveryAttempt_failsAsNotPrepared() throws Exception {
        Path root = temp.resolve("spool");
        MediaSpool spool = new MediaSpool(root, A, () -> now) {
            @Override
            java.nio.channels.FileLock tryLock(java.nio.channels.FileChannel channel, Path file) throws IOException {
                Files.delete(file);
                return super.tryLock(channel, file);
            }
        };

        assertThrows(java.io.UncheckedIOException.class, spool::start);
    }

    /** SV-106: an instance path that cannot become a directory fails the start at once, with its cause. */
    @Test
    void start_instancePathIsAFile_failsWithItsCause() throws Exception {
        Path root = temp.resolve("spool");
        Files.createDirectories(root);
        Files.writeString(root.resolve(A), "not a directory");
        MediaSpool spool = new MediaSpool(root, A, () -> now);

        long began = System.nanoTime();
        assertThrows(java.io.UncheckedIOException.class, spool::start);
        assertTrue(System.nanoTime() - began < MediaSpool.LOCK_WAIT.toNanos(), "no wait for a lock nobody holds");
    }

    /**
     * SV-106: the same, while a twin with the same id made and locked a new lock file: the lock of the deleted file
     * guards nothing, so the start is refused as for any id in use.
     */
    @Test
    void start_lockWonOnAReplacedLockFile_twinHoldsTheNewOne_refused() throws Exception {
        Path root = temp.resolve("spool");
        start(root, A).stop();
        Path lockFile = root.resolve(A).resolve(".lock");
        assumeTrue(fileKeys(root), "the file system tells files apart (not on Windows)");
        java.nio.channels.FileChannel[] twin = new java.nio.channels.FileChannel[1];
        MediaSpool spool = new MediaSpool(root, A, () -> now) {
            @Override
            java.nio.channels.FileLock tryLock(java.nio.channels.FileChannel channel, Path file) throws IOException {
                if (twin[0] == null) {
                    Files.delete(file);
                    twin[0] = java.nio.channels.FileChannel.open(file, java.nio.file.StandardOpenOption.CREATE_NEW,
                            java.nio.file.StandardOpenOption.WRITE);
                    twin[0].lock();
                }
                return super.tryLock(channel, file);
            }
        };
        try {
            assertThrows(IllegalStateException.class, spool::start);
        } finally {
            twin[0].close();
        }
    }

    /**
     * SV-106: the clean-up won the lock of a stopped directory's lock file that the start-up sweep of another instance
     * deleted meanwhile, and the instance of that id runs again on a new lock file: none of its bodies is touched.
     */
    @Test
    void sweepLeftBodies_lockWonOnAReplacedLockFile_runningInstancesBodiesKept() throws Exception {
        Path root = temp.resolve("spool");
        Path dir = root.resolve(A);
        Path[] live = new Path[1];
        MediaSpool sweeper = new MediaSpool(root, B, () -> now) {
            @Override
            java.nio.channels.FileLock tryLock(java.nio.channels.FileChannel channel, Path file) throws IOException {
                if (file.startsWith(dir.toAbsolutePath()) && live[0] == null) {
                    Files.delete(file);
                    MediaSpoolTest.this.start(root, A);
                    live[0] = Files.writeString(dir.resolve("body-live.part"), "in use for a long time");
                    age(dir);
                }
                return super.tryLock(channel, file);
            }
        };
        sweeper.start();
        started.add(sweeper);
        assumeTrue(fileKeys(root), "the file system tells files apart (not on Windows)");
        start(root, A).stop();
        Files.writeString(dir.resolve("body-left.part"), "stale");
        age(dir);

        sweeper.sweepLeftBodies();

        assertTrue(Files.exists(live[0]), "a running instance's body is never touched");
        assertTrue(Files.isRegularFile(dir.resolve(".lock")));
    }

    /** SV-106 (MED-06): only a failed read of the client's body is an incomplete body. */
    @Test
    void clientReadFails_bodyIncomplete() throws Exception {
        Path root = temp.resolve("spool");
        MediaSpool spool = start(root, A);
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("connection reset");
            }
        };

        assertThrows(MediaBodyIncompleteException.class, () -> spool.receive(broken, BYTES.length,
                now.plusSeconds(600)));
        assertEquals(0, bodies(root.resolve(A)));
    }

    /** SV-106 (MED-06): a full disk is reported as the spool's failure, with no path in the log, and keeps no file. */
    @Test
    void diskFull_spoolUnavailable_nothingKept_noPathLogged() throws Exception {
        Path root = temp.resolve("spool");
        MediaSpool spool = new MediaSpool(root, A, () -> now) {
            @Override
            OutputStream openForWrite(Path file) throws IOException {
                return new FilterOutputStream(super.openForWrite(file)) {
                    @Override
                    public void write(byte[] bytes, int from, int count) throws IOException {
                        throw new IOException("No space left on device");
                    }
                };
            }
        };
        spool.start();
        started.add(spool);
        ListAppender<ILoggingEvent> logs = capture();
        try {
            assertThrows(MediaSpoolUnavailableException.class, () -> spool.receive(new ByteArrayInputStream(BYTES),
                    BYTES.length, now.plusSeconds(600)));
        } finally {
            ((Logger) LoggerFactory.getLogger(MediaSpool.class)).detachAppender(logs);
        }

        assertEquals(0, bodies(root.resolve(A)));
        assertTrue(logs.list.stream().anyMatch(event -> event.getLevel() == Level.ERROR
                && event.getFormattedMessage().contains("No space left on device")), logs.list.toString());
        assertTrue(logs.list.stream().noneMatch(event -> event.getFormattedMessage().contains(A)
                || event.getFormattedMessage().contains("body-")), logs.list.toString());
    }

    /** SV-106 (MED-06): the disk fails after the file was opened; the caller can tell it from a fault of the store. */
    @Test
    void readOfTheSpooledFileFails_isRemembered() throws Exception {
        MediaSpool spool = new MediaSpool(temp.resolve("spool"), A, () -> now) {
            @Override
            InputStream openForRead(Path file) {
                return new InputStream() {
                    @Override
                    public int read() throws IOException {
                        throw new IOException("Input/output error");
                    }
                };
            }
        };
        spool.start();
        started.add(spool);

        try (SpooledBody body = spool.receive(new ByteArrayInputStream(BYTES), BYTES.length, now.plusSeconds(600));
             InputStream in = body.open()) {
            assertFalse(body.readFailed());
            assertThrows(IOException.class, () -> in.read(new byte[8]));
            assertTrue(body.readFailed());
        }
    }

    /** SV-106 (MED-06): the directory is gone, so no body file can be created; then a received file is gone. */
    @Test
    void directoryOrFileGone_spoolUnavailable_noPathLogged() throws Exception {
        Path root = temp.resolve("spool");
        MediaSpool spool = start(root, A);
        ListAppender<ILoggingEvent> logs = capture();
        try {
            try (SpooledBody body = spool.receive(new ByteArrayInputStream(BYTES), BYTES.length,
                    now.plusSeconds(600))) {
                Files.delete(root.resolve(A).resolve(bodyNames(root.resolve(A)).get(0)));
                assertThrows(MediaSpoolUnavailableException.class, body::open);
            }
            // the lock file is open while the spool runs, and Windows does not delete an open file
            spool.stop();
            Files.delete(root.resolve(A).resolve(".lock"));
            Files.delete(root.resolve(A));
            assertThrows(MediaSpoolUnavailableException.class, () -> spool.receive(new ByteArrayInputStream(BYTES),
                    BYTES.length, now.plusSeconds(600)));
        } finally {
            ((Logger) LoggerFactory.getLogger(MediaSpool.class)).detachAppender(logs);
        }

        assertEquals(2, logs.list.stream().filter(event -> event.getLevel() == Level.ERROR).count());
        assertTrue(logs.list.stream().noneMatch(event -> event.getFormattedMessage().contains(A)
                || event.getFormattedMessage().contains("body-")), logs.list.toString());
    }

    @Test
    void fileNames_areRandom() throws Exception {
        Path root = temp.resolve("spool");
        MediaSpool spool = start(root, A);

        try (SpooledBody first = spool.receive(new ByteArrayInputStream(BYTES), BYTES.length, now.plusSeconds(60));
             SpooledBody second = spool.receive(new ByteArrayInputStream(BYTES), BYTES.length,
                     now.plusSeconds(60))) {
            List<String> names = bodyNames(root.resolve(A));
            assertEquals(2, names.size());
            assertFalse(names.get(0).equals(names.get(1)));
        }
    }

    @Test
    void start_secondInstanceOnSharedDirectory_keepsTheFirstInstancesBodies() throws Exception {
        Path root = temp.resolve("spool");
        MediaSpool first = start(root, A);

        try (SpooledBody body = first.receive(new ByteArrayInputStream(BYTES), BYTES.length, now.plusSeconds(60))) {
            start(root, B);

            assertEquals(1, bodies(root.resolve(A)), "the running instance's body is kept");
            try (InputStream in = body.open()) {
                assertEquals(BYTES.length, in.readAllBytes().length);
            }
        }
    }

    @Test
    void start_instanceThatNoLongerRuns_itsLeftoversSwept() throws Exception {
        Path root = temp.resolve("spool");
        MediaSpool crashed = start(root, A);
        crashed.receive(new ByteArrayInputStream(BYTES), BYTES.length, now.plusSeconds(60));
        crashed.stop();
        Files.writeString(root.resolve(A).resolve("body-left-by-a-crash.part"), "stale");

        start(root, B);

        assertFalse(Files.exists(root.resolve(A)), "a stopped instance's directory is swept with its bodies");
        assertTrue(Files.isDirectory(root.resolve(B)));
    }

    /** Another process (a second API container on a shared volume) keeps its bodies while it runs, not after it dies. */
    @Test
    void start_instanceInAnotherProcess_keptWhileItRunsSweptAfterItDies() throws Exception {
        Path root = temp.resolve("spool");
        Path other = root.resolve(A);
        Files.createDirectories(other);
        Files.writeString(other.resolve("body-in-flight.part"), "live");
        Path holder = temp.resolve("HoldLock.java");
        Files.writeString(holder, """
                import java.nio.channels.FileChannel;
                import java.nio.file.Path;
                import java.nio.file.StandardOpenOption;
                public class HoldLock {
                    public static void main(String[] args) throws Exception {
                        FileChannel channel = FileChannel.open(Path.of(args[0]), StandardOpenOption.CREATE,
                                StandardOpenOption.WRITE);
                        channel.lock();
                        System.out.println("locked");
                        Thread.sleep(60_000);
                    }
                }
                """);
        String java = ProcessHandle.current().info().command().orElseThrow();
        Process process = new ProcessBuilder(java, holder.toString(), other.resolve(".lock").toString())
                .redirectErrorStream(true).start();
        try {
            try (java.io.BufferedReader out = new java.io.BufferedReader(new java.io.InputStreamReader(
                    process.getInputStream(), StandardCharsets.UTF_8))) {
                assertEquals("locked", out.readLine());
                start(root, B).stop();
                assertEquals(1, bodies(other), "a running instance in another process keeps its bodies");
                MediaSpool running = start(root, B);
                age(other);
                running.sweepLeftBodies();
                assertEquals(1, bodies(other), "however old they are, while it runs");
                running.stop();
            }
        } finally {
            process.destroyForcibly().waitFor();
        }

        start(root, B);

        assertFalse(Files.exists(other), "swept once that process is gone");
    }

    @Test
    void start_sameInstanceIdRunning_refusedToStart() {
        Path root = temp.resolve("spool");
        start(root, A);

        MediaSpool twin = new MediaSpool(root, A, () -> now);
        assertThrows(IllegalStateException.class, twin::start);
    }

    @Test
    void start_rootFilesOfTheEarlierLayout_sweptOnlyWhenOlderThanAnHour() throws Exception {
        Path root = temp.resolve("spool");
        Files.createDirectories(root);
        Path old = Files.writeString(root.resolve("body-old.part"), "stale");
        Files.setLastModifiedTime(old, FileTime.from(now.minus(Duration.ofMinutes(61))));
        Path recent = Files.writeString(root.resolve("body-recent.part"), "maybe live");
        Files.setLastModifiedTime(recent, FileTime.from(now.minus(Duration.ofMinutes(59))));
        Path other = Files.writeString(root.resolve("notes.txt"), "not a body");
        Files.setLastModifiedTime(other, FileTime.from(now.minus(Duration.ofHours(2))));

        MediaSpool spool = start(root, A);

        assertFalse(Files.exists(old), "spec A-17: gone at most an hour after receipt");
        assertTrue(Files.exists(recent), "a body of a running instance of the earlier version is kept");
        assertTrue(Files.exists(other), "only bodies are swept");
        spool.sweepLeftBodies();
        assertTrue(Files.exists(other), "only bodies are swept, by the clean-up too");
    }

    @Test
    void instanceId_notOnePathSegment_refused() {
        Path root = temp.resolve("spool");

        for (String id : List.of("", "../x", "a/b", "a\\b", ".")) {
            assertThrows(IllegalArgumentException.class, () -> new MediaSpool(root, id, () -> now), id);
        }
    }

    /** SV-415: a disk too small for every body at once is told at start-up; the server starts, no path is logged. */
    @Test
    void diskSmallerThanEveryBodyAtOnce_oneWarnWithBothNumbersAndTheSetting_starts() throws Exception {
        ListAppender<ILoggingEvent> logs = capture();
        try {
            MediaSpool spool = startOnDisk(true, 16 * MediaFileRules.MAX_FILE_BYTES - 1);

            assertEquals(1, logs.list.size(), logs.list.toString());
            assertEquals(Level.WARN, logs.list.get(0).getLevel());
            String message = logs.list.get(0).getFormattedMessage();
            assertTrue(message.contains("holds 319 MiB"), message);
            assertTrue(message.contains("need 320 MiB"), message);
            assertTrue(message.contains("app.survey.media.bodies.per-instance"), message);
            assertFalse(message.contains(temp.getFileName().toString()), message);
            spool.receive(new ByteArrayInputStream(BYTES), BYTES.length, now.plusSeconds(600)).close();
        } finally {
            ((Logger) LoggerFactory.getLogger(MediaSpool.class)).detachAppender(logs);
        }
    }

    /** SV-415: enough room, an unknown size (0 on a tmpfs without a limit) and uploads switched off are no warning. */
    @Test
    void diskLargeEnough_sizeUnknown_orUploadsOff_noWarn_starts() throws Exception {
        ListAppender<ILoggingEvent> logs = capture();
        try {
            startOnDisk(true, 16 * MediaFileRules.MAX_FILE_BYTES).stop();
            startOnDisk(true, 0).stop();
            startOnDisk(true, null).stop();
            startOnDisk(false, 1).stop();

            assertEquals(2, logs.list.stream().filter(event -> event.getFormattedMessage().contains("is not known"))
                    .count(), logs.list.toString());
            assertTrue(logs.list.stream().noneMatch(event -> event.getLevel().isGreaterOrEqual(Level.WARN)),
                    logs.list.toString());
            assertTrue(logs.list.stream().noneMatch(event -> event.getFormattedMessage()
                    .contains(temp.getFileName().toString())), logs.list.toString());
        } finally {
            ((Logger) LoggerFactory.getLogger(MediaSpool.class)).detachAppender(logs);
        }
    }

    /** SV-415: the size comes from the real disk of the spool directory (no disk holds 40 PiB). */
    @Test
    void diskSize_readFromTheSpoolDirectory() {
        ListAppender<ILoggingEvent> logs = capture();
        try {
            MediaProperties media = properties(true);
            media.getBodies().setPerInstance(Integer.MAX_VALUE);
            MediaSpool spool = new MediaSpool(media, () -> now);
            started.add(spool);
            spool.start();

            assertEquals(1, logs.list.size(), logs.list.toString());
            assertEquals(Level.WARN, logs.list.get(0).getLevel());
        } finally {
            ((Logger) LoggerFactory.getLogger(MediaSpool.class)).detachAppender(logs);
        }
    }

    /** A started spool on a disk of that size; null: the size cannot be read. */
    private MediaSpool startOnDisk(boolean uploads, Number size) {
        MediaSpool spool = new MediaSpool(properties(uploads), () -> now) {
            @Override
            long diskBytes() throws IOException {
                if (size == null) {
                    throw new IOException("Mount point not found: " + temp);
                }
                return size.longValue();
            }
        };
        started.add(spool);
        spool.start();
        return spool;
    }

    private MediaProperties properties(boolean uploads) {
        MediaProperties media = new MediaProperties();
        media.setSpoolDir(temp.resolve("spool").toString());
        media.setUploadEnabled(uploads);
        return media;
    }

    private MediaSpool start(Path root, String instanceId) {
        MediaSpool spool = new MediaSpool(root, instanceId, () -> now);
        spool.start();
        started.add(spool);
        return spool;
    }

    /** A started spool whose disk refuses to delete while the flag is set. */
    private MediaSpool startRefusingDeletes(Path root, AtomicBoolean refuses) {
        MediaSpool spool = new MediaSpool(root, A, () -> now) {
            @Override
            void delete(Path file) throws IOException {
                if (refuses.get()) {
                    throw new AccessDeniedException(file.toString());
                }
                super.delete(file);
            }
        };
        spool.start();
        started.add(spool);
        return spool;
    }

    /** A started spool whose disk refuses to delete the files of these names while they are in the set. */
    private MediaSpool startRefusing(Path root, String instanceId, Set<String> refused) {
        MediaSpool spool = new MediaSpool(root, instanceId, () -> now) {
            @Override
            void delete(Path file) throws IOException {
                if (refused.contains(file.getFileName().toString())) {
                    throw new AccessDeniedException(file.toString());
                }
                super.delete(file);
            }
        };
        spool.start();
        started.add(spool);
        return spool;
    }

    /** Makes every body file of the directory look a day old. */
    private static void age(Path dir) throws IOException {
        for (Path file : paths(dir)) {
            Files.setLastModifiedTime(file, FileTime.from(Instant.parse("2026-11-01T03:00:00Z")));
        }
    }

    private static List<Path> paths(Path dir) throws IOException {
        try (Stream<Path> listed = Files.list(dir)) {
            return listed.filter(path -> path.getFileName().toString().startsWith("body-")).toList();
        }
    }

    /** Whether the file system gives files an identity (an inode), as Linux does; Windows gives none. */
    private static boolean fileKeys(Path path) throws IOException {
        return Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class).fileKey() != null;
    }

    private static ListAppender<ILoggingEvent> capture() {
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(MediaSpool.class)).addAppender(logs);
        return logs;
    }

    private static long bodies(Path dir) throws Exception {
        return bodyNames(dir).size();
    }

    private static List<String> bodyNames(Path dir) throws Exception {
        try (Stream<Path> listed = Files.list(dir)) {
            return listed.map(path -> path.getFileName().toString()).filter(name -> name.startsWith("body-"))
                    .toList();
        }
    }
}
