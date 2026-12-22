package vn.sunvibe.survey.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.ByteArrayInputStream;
import java.time.Duration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import vn.sunvibe.media.scan.MalwareScanner.ScanVerdict;
import vn.sunvibe.media.scan.ClamAvScanner;
import vn.sunvibe.media.common.ScanSamples;

/**
 * The ClamAV adapter against a real {@code clamd} (survey-media spec A-15; plan PD-7): EICAR is FOUND, a clean JPEG is
 * OK, VERSION carries a signature date. The image loads its signatures at start, so this is slow and tagged:
 * {@code ./gradlew :app:realClamdTest}. The start waits for clamd's own answer, the image's check that a PING gets a
 * PONG: Testcontainers' port check only searches {@code /proc/net/tcp} for the port's digits, which another connection's
 * port, queue or timer can hold while clamd still loads, and then every scan is silence (SV-370).
 */
@Tag("real-clamd")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RealClamdScannerTest {

	static final DockerImageName CLAMAV = DockerImageName.parse(
			"clamav/clamav:1.5.5@sha256:46eb6eaa5c37f92e472b9347090a5bb09f6d2ed57a0fce36af0843ddea98eddd");

	private final GenericContainer<?> clamd = new GenericContainer<>(CLAMAV)
			.withExposedPorts(3310)
			// The signatures of the pinned image: no download from ClamAV's servers and no reload under a test
			.withEnv("CLAMAV_NO_FRESHCLAMD", "true")
			.waitingFor(Wait.forSuccessfulCommand("clamdcheck.sh").withStartupTimeout(Duration.ofMinutes(10)));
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

	/** The digest decides what runs, not the tag beside it, so the image is asked for its release (SV-392). */
	@Test
	void engine_isThePatchedRelease() throws Exception {
		String version = clamd.execInContainer("clamd", "--version").getStdout();

		assertEquals("ClamAV 1.5.5", version.split("/")[0].strip(), version);
	}

	@Test
	void eicar_isFound() {
		assertEquals(ScanVerdict.FOUND, scanner.scan(new ByteArrayInputStream(ScanSamples.eicar())));
	}

	@Test
	void cleanJpeg_isOk() {
		assertEquals(ScanVerdict.CLEAN, scanner.scan(new ByteArrayInputStream(ScanSamples.cleanJpeg())));
	}

	@Test
	void version_hasASignatureDate() {
		assertNotNull(scanner.signatureDate());
	}
}
