package vn.sunvibe.survey.media;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * The runtime folders of docker/clamav/compose.yaml (SV-357). Docker mounts a tmpfs with a {@code uid} and no
 * {@code mode} as 1777 when the container is made, and as 755 when it is started again. clamd runs as root without
 * capabilities, so it cannot write in a folder of another user that is 755: it could not bind its socket after a
 * restart of Docker and stayed in a restart loop. It reads the committed file and needs no Docker.
 */
class ClamavRuntimeFolderTest {

	private static final Path COMPOSE = Path.of("..", "docker", "clamav", "compose.yaml");

	@Test
	void compose_clamdFoldersOfAnotherUser_nameTheirMode() throws IOException {
		List<String> ofAnotherUser = tmpfs("clamd").stream().filter(mount -> mount.contains("uid=")).toList();

		assertThat(ofAnotherUser).isNotEmpty().allMatch(mount -> mount.matches(".*[:,]mode=1777(,.*)?"));
	}

	@SuppressWarnings("unchecked")
	private static List<String> tmpfs(String service) throws IOException {
		Map<String, Object> compose = new Yaml().load(Files.readString(COMPOSE));
		return (List<String>) ((Map<String, Map<String, Object>>) compose.get("services")).get(service).get("tmpfs");
	}
}
