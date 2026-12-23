package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import vn.sunvibe.survey.core.infrastructure.config.MediaProperties;

/**
 * The deployment check of ADR-013 decision 2 (listing-publish E06-S12 spec 5.11, S12-AC-16): survey's and the listing's
 * processor keep apart in both compose files, by the uids of their runs and by their networks, each within a memory limit
 * that holds its runs, and the shared clamd has a thread for every scan and probe. It reads the committed files; the
 * runbook (scripts/ops/README.md section 7) asks the same of a running host. A service that names no network is on the
 * project's network "default", as Compose has it.
 */
class ListingMediaDeploymentFilesTest {

	private static final Path DOCKER = Path.of("..", "docker");
	private static final String PRODUCTION = "compose.yaml";
	private static final List<String> COMPOSE_FILES = List.of(PRODUCTION, "compose.dev.yaml");
	private static final String SURVEY = "media-processor";
	private static final String LISTING = "listing-media-processor";
	/** What a memory limit leaves beside its runs, for the supervisor and the files it holds while they pass. */
	private static final long SUPERVISOR_MIB = 512;
	/** What the two instances may differ in; everything else is the hardening they share. */
	private static final Set<String> OWN_KEYS = Set.of("command", "pids_limit", "mem_limit", "memswap_limit", "cpus",
			"networks", "ports");
	private static final int API_INSTANCES = 2;
	private static final int LISTING_SCANS = 1;
	private static final int PROBE = 1;

	private final String supervisor = read(DOCKER.resolve("media-processor").resolve("supervisor").resolve("supervisor.py"));

	@Test
	void composeFiles_uidRanges_doNotOverlap() {
		for (String file : COMPOSE_FILES) {
			UidRange survey = uids(service(file, SURVEY));
			UidRange listing = uids(service(file, LISTING));

			assertTrue(survey.last() < listing.first() || listing.last() < survey.first(),
					file + ": survey " + survey + ", listing " + listing);
			assertEquals(new UidRange(10101, 10103), survey, file);
			assertEquals(new UidRange(10201, 10202), listing, file);
		}
	}

	@Test
	void composeFiles_memoryLimits_holdTheirRuns() {
		long runMib = number(supervisor, "\"--memory-bytes\", type=int, default=(\\d+) \\* 1024 \\* 1024\\)");
		assertEquals(1536, runMib);
		for (String file : COMPOSE_FILES) {
			for (String name : List.of(SURVEY, LISTING)) {
				Map<String, Object> service = service(file, name);
				long needed = runs(service) * runMib + SUPERVISOR_MIB;
				long limit = mib(service.get("mem_limit"));

				assertTrue(limit >= needed, file + ", " + name + ": " + limit + " MiB, its runs need " + needed);
				assertEquals(service.get("mem_limit"), service.get("memswap_limit"), file + ", " + name + ": no swap");
			}
		}
	}

	@Test
	void composeFiles_networks_neverShared() {
		for (String file : COMPOSE_FILES) {
			Set<String> survey = networks(service(file, SURVEY));
			Set<String> listing = networks(service(file, LISTING));

			assertTrue(Collections.disjoint(survey, listing), file + ": survey " + survey + ", listing " + listing);
		}
	}

	@Test
	void compose_bothNetworks_internal() {
		Map<String, Object> defined = mapping(compose(PRODUCTION).get("networks"));
		for (String name : List.of(SURVEY, LISTING)) {
			for (String network : networks(service(PRODUCTION, name))) {
				assertEquals(true, mapping(defined.get(network)).get("internal"), name + " on " + network);
			}
		}
	}

	@Test
	void composeFiles_hardening_sameForBothInstances() {
		for (String file : COMPOSE_FILES) {
			assertEquals(shared(service(file, SURVEY)), shared(service(file, LISTING)), file);
		}
	}

	@Test
	void clamd_threads_coverEveryScanAndProbe() {
		int surveyScans = new MediaProperties().getWorker().getConcurrency();
		int needed = API_INSTANCES * (surveyScans + PROBE + LISTING_SCANS + PROBE);
		int threads = number(read(DOCKER.resolve("clamav").resolve("clamd.conf")), "(?m)^MaxThreads\\s+(\\d+)\\s*$");

		assertAll(
				() -> assertEquals(10, needed),
				() -> assertTrue(threads >= needed, "MaxThreads " + threads + ", the scans and probes need " + needed));
	}

	private record UidRange(int first, int last) {
	}

	/** Slot n runs as the base plus n; the base comes from the option, else from the supervisor's own default. */
	private UidRange uids(Map<String, Object> service) {
		int base = option(service, "--slot-uid-base", number(supervisor, "(?m)^SLOT_UID_BASE = (\\d+)\\s*$"));
		return new UidRange(base + 1, base + runs(service));
	}

	private int runs(Map<String, Object> service) {
		return option(service, "--max-runs", number(supervisor, "\"--max-runs\", type=int, default=(\\d+)\\)"));
	}

	private static int option(Map<String, Object> service, String name, int otherwise) {
		List<String> command = texts((Collection<?>) service.get("command"));
		int at = command.indexOf(name);
		return at < 0 ? otherwise : Integer.parseInt(command.get(at + 1));
	}

	private static Set<String> networks(Map<String, Object> service) {
		assertFalse(service.containsKey("network_mode"), "a network mode goes past the networks");
		Object networks = service.get("networks");
		if (networks == null) {
			return Set.of("default");
		}
		return Set.copyOf(texts(networks instanceof Map<?, ?> named ? named.keySet() : (Collection<?>) networks));
	}

	private static Map<String, Object> shared(Map<String, Object> service) {
		Map<String, Object> shared = new LinkedHashMap<>(service);
		shared.keySet().removeAll(OWN_KEYS);
		return shared;
	}

	/** A Compose size in MiB. */
	private static long mib(Object size) {
		Matcher matcher = Pattern.compile("(\\d+)([mg])").matcher(String.valueOf(size));
		assertTrue(matcher.matches(), "a size in MiB or GiB: " + size);
		return Long.parseLong(matcher.group(1)) * (matcher.group(2).equals("g") ? 1024 : 1);
	}

	private static Map<String, Object> service(String file, String name) {
		Object service = mapping(compose(file).get("services")).get(name);
		assertNotNull(service, file + " has the service " + name);
		return mapping(service);
	}

	private static Map<String, Object> compose(String file) {
		return mapping(new Yaml().load(read(DOCKER.resolve("media-processor").resolve(file))));
	}

	private static Map<String, Object> mapping(Object node) {
		Map<String, Object> mapping = new LinkedHashMap<>();
		if (node instanceof Map<?, ?> entries) {
			entries.forEach((key, value) -> mapping.put(String.valueOf(key), value));
		}
		return mapping;
	}

	private static List<String> texts(Collection<?> nodes) {
		return nodes.stream().map(String::valueOf).collect(Collectors.toList());
	}

	private static int number(String text, String pattern) {
		Matcher matcher = Pattern.compile(pattern).matcher(text);
		assertTrue(matcher.find(), "the file sets " + pattern);
		return Integer.parseInt(matcher.group(1));
	}

	private static String read(Path file) {
		try {
			return Files.readString(file);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
