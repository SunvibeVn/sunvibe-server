package vn.sunvibe.survey.media;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import vn.sunvibe.survey.core.domain.policy.media.MediaFileRules;
import vn.sunvibe.survey.core.infrastructure.config.MediaProperties;

/**
 * The memory of the API in docker/test-env/compose.yaml (SV-069): its /tmp holds the photo spool, and a tmpfs is memory
 * of the container. It reads the committed file and needs no Docker.
 */
class TestEnvSpoolSizeTest {

	private static final Path COMPOSE = Path.of("..", "docker", "test-env", "compose.yaml");
	private static final long MIB = 1024 * 1024;
	/** What the JVM has outside its heap: metaspace, code, threads, direct buffers. */
	private static final long OUTSIDE_THE_HEAP = 768;

	@Test
	void tmp_holdsEveryBodyOfTheSpoolAtOnce_withRoomForTheOtherFiles() throws IOException {
		long spool = new MediaProperties().getBodies().getPerInstance() * MediaFileRules.MAX_FILE_BYTES / MIB;

		assertThat(tmp()).as("MiB of /tmp; the spool needs %d", spool).isGreaterThanOrEqualTo(spool + 32);
	}

	@Test
	void memoryLimit_holdsTheHeapAFullTmpAndTheRestOfTheJvm() throws IOException {
		String options = ((Map<?, ?>) api().get("environment")).get("JAVA_TOOL_OPTIONS").toString();
		long heap = mib(options, "-Xmx(\\d+)m");

		assertThat(mib(api().get("mem_limit").toString(), "^(\\d+)m$"))
				.isGreaterThanOrEqualTo(heap + tmp() + OUTSIDE_THE_HEAP);
	}

	private static long tmp() throws IOException {
		return mib(String.join("\n", mounts()), "(?m)^/tmp:(?:.*,)?size=(\\d+)m(?:,.*)?$");
	}

	@SuppressWarnings("unchecked")
	private static List<String> mounts() throws IOException {
		return (List<String>) api().get("tmpfs");
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> api() throws IOException {
		Map<String, Object> compose = new Yaml().load(Files.readString(COMPOSE));
		return ((Map<String, Map<String, Object>>) compose.get("services")).get("api");
	}

	private static long mib(String text, String pattern) {
		Matcher matcher = Pattern.compile(pattern).matcher(text);
		assertThat(matcher.find()).as("%s in \"%s\"", pattern, text).isTrue();
		return Long.parseLong(matcher.group(1));
	}
}
