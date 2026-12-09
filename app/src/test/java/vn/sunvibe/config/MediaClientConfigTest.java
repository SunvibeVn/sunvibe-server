package vn.sunvibe.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import vn.sunvibe.survey.core.application.shared.external.media.ImageNormalizer;
import vn.sunvibe.survey.core.application.shared.external.media.MalwareScanner;
import vn.sunvibe.survey.core.application.shared.external.media.MediaObjectStore;
import vn.sunvibe.survey.core.application.shared.media.MediaClock;
import vn.sunvibe.survey.core.domain.model.media.ProbeResult;
import vn.sunvibe.survey.core.infrastructure.config.MediaProperties;
import vn.sunvibe.survey.core.infrastructure.media.processor.MediaProcessorConfig;
import vn.sunvibe.survey.core.infrastructure.media.scan.MediaScannerConfig;
import vn.sunvibe.survey.core.infrastructure.media.store.MediaStoreConfig;

/**
 * survey-media spec 5.1, A-1 (configuration): each value of {@code app.survey.media.store}, {@code scanner} and
 * {@code processor.kind} builds the same implementation; the stub scanner reads the media clock as its signature date;
 * the processor version comes from configuration. A pin of the wiring before and after the media clients move into the
 * media library (ADR-013 decision 2). Implementations are compared by simple class name.
 */
class MediaClientConfigTest {

	private static final Instant CLOCK = Instant.parse("2026-12-09T08:00:00Z");

	@EnableConfigurationProperties(MediaProperties.class)
	static class Bound {
	}

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withUserConfiguration(Bound.class, MediaStoreConfig.class, MediaScannerConfig.class,
					MediaProcessorConfig.class)
			.withBean(MediaClock.class, () -> () -> CLOCK);

	@Test
	void storeNone_buildsUnconfiguredStore() {
		runner.run(context -> assertEquals("UnconfiguredMediaObjectStore",
				context.getBean(MediaObjectStore.class).getClass().getSimpleName()));
	}

	@Test
	void storeLocal_buildsLocalStore(@TempDir Path root) {
		runner.withPropertyValues("app.survey.media.store=local", "app.survey.media.local.root=" + root)
				.run(context -> assertEquals("LocalMediaObjectStore",
						context.getBean(MediaObjectStore.class).getClass().getSimpleName()));
	}

	@Test
	void storeS3_buildsS3StoreWithoutConnecting() {
		runner.withPropertyValues("app.survey.media.store=s3", "app.survey.media.s3.endpoint=http://127.0.0.1:9",
				"app.survey.media.s3.quarantine-bucket=q", "app.survey.media.s3.media-bucket=m",
				"app.survey.media.s3.access-key-id=id", "app.survey.media.s3.secret-access-key=secret")
				.run(context -> assertEquals("S3MediaObjectStore",
						context.getBean(MediaObjectStore.class).getClass().getSimpleName()));
	}

	@Test
	void scannerStub_buildsStubReadingTheMediaClock() {
		runner.withPropertyValues("app.survey.media.scanner=stub").run(context -> {
			MalwareScanner scanner = context.getBean(MalwareScanner.class);
			assertEquals("StubMalwareScanner", scanner.getClass().getSimpleName());
			assertEquals(ProbeResult.PASSED, scanner.probe(CLOCK));
			assertEquals(ProbeResult.WRONG_ANSWER, scanner.probe(CLOCK.plus(Duration.ofHours(49))));
		});
	}

	@Test
	void scannerClamav_buildsClamAvScanner() {
		runner.withPropertyValues("app.survey.media.scanner=clamav", "app.survey.media.clamav.host=127.0.0.1")
				.run(context -> assertEquals("ClamAvScanner",
						context.getBean(MalwareScanner.class).getClass().getSimpleName()));
	}

	@Test
	void scannerNone_probeIncomplete() {
		runner.run(context -> assertEquals(ProbeResult.INCOMPLETE,
				context.getBean(MalwareScanner.class).probe(CLOCK)));
	}

	@Test
	void processorIsolated_buildsClientWithConfiguredVersion() {
		runner.withPropertyValues("app.survey.media.processor.kind=isolated",
				"app.survey.media.processor.host=127.0.0.1", "app.survey.media.processor.port=9",
				"app.survey.media.processor.version=test-7").run(context -> {
					ImageNormalizer normalizer = context.getBean(ImageNormalizer.class);
					assertEquals("IsolatedProcessorClient", normalizer.getClass().getSimpleName());
					assertEquals("test-7", normalizer.processorVersion());
				});
	}

	@Test
	void processorNone_probeIncompleteVersionNone() {
		runner.run(context -> {
			ImageNormalizer normalizer = context.getBean(ImageNormalizer.class);
			assertEquals(ProbeResult.INCOMPLETE, normalizer.probe());
			assertEquals("none", normalizer.processorVersion());
		});
	}
}
