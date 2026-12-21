package vn.sunvibe.survey.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * The image pin of docker/clamav/compose.yaml (SV-392): clamd and freshclam run the image the {@code real-clamd} tests
 * run, by digest, so what those tests prove holds for the committed deployment. It reads the committed file and needs no
 * Docker.
 */
class ClamavDeploymentFilesTest {

	private static final Path COMPOSE = Path.of("..", "docker", "clamav", "compose.yaml");

	@Test
	void compose_clamdAndFreshclam_runTheTestedImageByDigest() throws IOException {
		Map<String, Map<String, Object>> services = services();
		String tested = RealClamdScannerTest.CLAMAV.asCanonicalNameString();

		assertAll(
				() -> assertThat(tested).matches("clamav/clamav:[^@]+@sha256:[0-9a-f]{64}"),
				() -> assertThat(services.get("clamd").get("image")).isEqualTo(tested),
				() -> assertThat(services.get("freshclam").get("image")).isEqualTo(tested));
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Map<String, Object>> services() throws IOException {
		Map<String, Object> compose = new Yaml().load(Files.readString(COMPOSE));
		return (Map<String, Map<String, Object>>) compose.get("services");
	}
}
