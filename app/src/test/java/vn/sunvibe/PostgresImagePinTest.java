package vn.sunvibe;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * The tests and docker/test-env/compose.yaml run the same PostgreSQL release, so what the tests prove (a query plan, a
 * lock, a migration) holds for the committed deployment. It reads committed files and needs no Docker.
 */
class PostgresImagePinTest {

	private static final Path COMPOSE = Path.of("..", "docker", "test-env", "compose.yaml");
	private static final Path TESTS = Path.of("src", "test", "java");
	private static final Pattern IMAGE_LITERAL = Pattern.compile("\"postgres:\\d");

	@Test
	void compose_runsTheReleaseOfTheTests_byDigest() throws IOException {
		String release = PostgresContainerConfig.IMAGE.getVersionPart().replaceFirst("-alpine$", "");

		assertThat(release).matches("\\d+\\.\\d+");
		assertThat(composeImage()).matches("postgres:" + release.replace(".", "\\.") + "-trixie@sha256:[0-9a-f]{64}");
	}

	@Test
	void testSources_nameThePostgresImageInOnePlace() throws IOException {
		try (Stream<Path> files = Files.walk(TESTS)) {
			List<String> naming = files.filter(file -> file.toString().endsWith(".java"))
					.filter(file -> IMAGE_LITERAL.matcher(read(file)).find())
					.map(file -> file.getFileName().toString())
					.toList();

			assertThat(naming).containsExactly("PostgresContainerConfig.java");
		}
	}

	private static String read(Path file) {
		try {
			return Files.readString(file);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	@SuppressWarnings("unchecked")
	private static String composeImage() throws IOException {
		Map<String, Object> compose = new Yaml().load(Files.readString(COMPOSE));
		return ((Map<String, Map<String, Object>>) compose.get("services")).get("postgres").get("image").toString();
	}
}
