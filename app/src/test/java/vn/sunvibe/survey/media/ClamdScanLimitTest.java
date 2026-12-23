package vn.sunvibe.survey.media;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

import vn.sunvibe.media.scan.ClamAvScanner;
import vn.sunvibe.media.scan.MalwareScanner.ScanVerdict;

/**
 * What a real {@code clamd} with docker/clamav/clamd.conf answers for a file it may not scan to its end (survey-media
 * spec 4.5 scan row, A-7; SV-395): {@code AlertExceedsMax yes} makes it name the limit, and the adapter reads that name
 * as a per-file condition, neither clean nor malware. Without the setting the engine answers OK for the same file. The
 * limit reached here is MaxFileSize; MaxScanSize and MaxScanTime are not covered.
 */
@Tag("real-clamd")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ClamdScanLimitTest {

	private static final int MEGABYTE = 1024 * 1024;
	private static final String CONFIG = "/etc/clamav-sunvibe/clamd.conf";

	private final GenericContainer<?> clamd = new GenericContainer<>(RealClamdScannerTest.CLAMAV)
			.withExposedPorts(3310)
			.withCreateContainerCmdModifier(cmd -> cmd.withEntrypoint("clamd", "--foreground",
					"--config-file=" + CONFIG))
			.withCopyFileToContainer(MountableFile.forHostPath(Path.of("..", "docker", "clamav", "clamd.conf")), CONFIG)
			.withTmpFs(Map.of("/run/clamav", "rw", "/tmp", "rw"))
			.waitingFor(Wait.forSuccessfulCommand("clamdscan --ping 1 --config-file=" + CONFIG)
					.withStartupTimeout(Duration.ofMinutes(5)));
	private ClamAvScanner scanner;

	@BeforeAll
	void start() {
		clamd.start();
		scanner = new ClamAvScanner(clamd.getHost(), clamd.getMappedPort(3310), null, Duration.ofSeconds(60));
	}

	@AfterAll
	void stop() {
		clamd.stop();
	}

	/** A few kilobytes to send that unpack to more than MaxFileSize, 25 MB. */
	@Test
	void contentPastTheScanLimit_isAPerFileCondition() throws IOException {
		assertEquals(ScanVerdict.perFileCondition("SCAN_LIMIT"), scan(30 * MEGABYTE));
	}

	/** The same kind of file inside the limits, so the answer above is about the size and not about the format. */
	@Test
	void contentWithinTheScanLimits_isClean() throws IOException {
		assertEquals(ScanVerdict.CLEAN, scan(MEGABYTE));
	}

	private ScanVerdict scan(int unpackedSize) throws IOException {
		ByteArrayOutputStream packed = new ByteArrayOutputStream();
		try (GZIPOutputStream gzip = new GZIPOutputStream(packed)) {
			gzip.write(new byte[unpackedSize]);
		}
		return scanner.scan(new ByteArrayInputStream(packed.toByteArray()));
	}
}
