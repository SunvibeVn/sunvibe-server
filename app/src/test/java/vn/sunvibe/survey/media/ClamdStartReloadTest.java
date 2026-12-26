package vn.sunvibe.survey.media;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.yaml.snakeyaml.Yaml;

import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.Capability;

/**
 * clamd at its start, run as docker/clamav/compose.yaml says (its entrypoint, mounts, memory limit, read-only root and
 * dropped capabilities), while freshclam writes the signatures volume. clamd opens its sockets and records the state of
 * the folder only after it has loaded the signatures, so what changes during the load reaches neither a notification nor
 * its SelfCheck, which then says "Database status OK" for good. Tagged {@code real-clamd}.
 */
@Tag("real-clamd")
class ClamdStartReloadTest {

	private static final Path FOLDER = Path.of("..", "docker", "clamav");
	private static final String CONFIG = "--config-file=/etc/clamav-sunvibe/clamd.conf";
	private static final String TEXT = "SUNVIBE-ADDED-WHILE-CLAMD-LOADS";

	private final String signatures = "clamd-start-reload-" + UUID.randomUUID();
	private GenericContainer<?> updater;
	private GenericContainer<?> clamd;

	@BeforeEach
	void start() throws IOException {
		// freshclam's side of the volume; Docker fills a new volume with the image's own signatures
		updater = new GenericContainer<>(RealClamdScannerTest.CLAMAV).withCreateContainerCmdModifier(cmd -> {
			cmd.withEntrypoint("sleep", "900").withUser("100:101");
			cmd.getHostConfig().withBinds(Bind.parse(signatures + ":/var/lib/clamav"));
		});
		updater.start();
		clamd = committedClamd();
		clamd.start();
	}

	@AfterEach
	void stop() {
		if (clamd != null) {
			clamd.stop();
		}
		updater.stop();
		DockerClientFactory.instance().client().removeVolumeCmd(signatures).exec();
	}

	@Test
	void signatureAddedWhileClamdLoads_isKnownWithoutARestart() throws Exception {
		// clamd holds a signature file open: it has listed the folder and is loading
		await("clamd loads its signatures", Duration.ofSeconds(60),
				() -> inClamd("ls -l /proc/1/fd").contains("/var/lib/clamav/"));
		String hex = HexFormat.of().formatHex(TEXT.getBytes(StandardCharsets.US_ASCII));
		updater.execInContainer("sh", "-c", "echo 'Sunvibe.Test.Added:0:*:" + hex + "' > /var/lib/clamav/added.ndb");
		assertNotEquals(0, ping(), "clamd was ready before the change: the test did not hit the load");

		await("clamd answers", Duration.ofMinutes(5), () -> ping() == 0);

		// Far below the 600 s of SelfCheck, which would not find it either
		await("clamd knows the added signature", Duration.ofSeconds(90),
				() -> inClamd("echo " + TEXT + " | clamdscan " + CONFIG + " -").contains("Sunvibe.Test.Added"));
	}

	private long ping() throws Exception {
		return clamd.execInContainer("clamdscan", CONFIG, "--ping", "1").getExitCode();
	}

	private String inClamd(String command) throws Exception {
		return clamd.execInContainer("sh", "-c", command).getStdout();
	}

	private static void await(String what, Duration limit, Callable<Boolean> condition) throws Exception {
		long end = System.nanoTime() + limit.toNanos();
		boolean met = condition.call();
		while (!met && System.nanoTime() < end) {
			Thread.sleep(200);
			met = condition.call();
		}
		assertTrue(met, "not within " + limit + ": " + what);
	}

	@SuppressWarnings("unchecked")
	private GenericContainer<?> committedClamd() throws IOException {
		Map<String, Object> compose = new Yaml().load(Files.readString(FOLDER.resolve("compose.yaml")));
		Map<String, Object> service = ((Map<String, Map<String, Object>>) compose.get("services")).get("clamd");
		List<Bind> binds = new ArrayList<>();
		for (String volume : (List<String>) service.get("volumes")) {
			binds.add(Bind.parse(volume.startsWith("./")
					? FOLDER.resolve(volume.substring(2, volume.indexOf(':'))).toAbsolutePath().normalize()
							+ volume.substring(volume.indexOf(':'))
					: volume.replaceFirst("^signatures:", signatures + ":")));
		}
		Map<String, String> tmpfs = new java.util.HashMap<>();
		for (String mount : (List<String>) service.get("tmpfs")) {
			tmpfs.put(mount.substring(0, mount.indexOf(':')), mount.substring(mount.indexOf(':') + 1));
		}
		// Two sets of signatures are in memory while clamd loads again
		String memory = (String) service.get("mem_limit");
		assertTrue(memory.matches("\\d+g"), memory);
		long memoryBytes = Long.parseLong(memory.replace("g", "")) << 30;
		List<String> entrypoint = (List<String>) service.get("entrypoint");
		return new GenericContainer<>(RealClamdScannerTest.CLAMAV).withCreateContainerCmdModifier(cmd -> {
			cmd.withEntrypoint(entrypoint.toArray(String[]::new));
			cmd.getHostConfig().withBinds(binds).withTmpFs(tmpfs).withReadonlyRootfs(true).withMemory(memoryBytes)
					.withCapDrop(Capability.ALL).withSecurityOpts(List.of("no-new-privileges:true"));
		});
	}
}
