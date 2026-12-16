package vn.sunvibe.survey.media;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * The cleanup of {@link ClamdIsolationProbeTest} (SV-373). That class runs only in {@code realClamdTest}; this one runs
 * in the normal build, so it starts no container and stands a small file in for the signatures.
 */
class ClamdIsolationProbeCleanupTest {

	@Test
	void stop_signaturesFolderHoldsFiles_deletesTheFolder() throws Exception {
		ClamdIsolationProbeTest probe = new ClamdIsolationProbeTest();
		Path signatures = probe.createSignaturesFolder();
		Files.writeString(signatures.resolve("main.cvd"), "signatures");

		probe.stop();

		assertThat(signatures).doesNotExist();
	}
}
