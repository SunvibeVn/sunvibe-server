package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * The listing job's keys as shipped (listing-publish E06-S7c spec E06S7c-D2, section 4): on every 30 seconds in the base
 * file, so in every profile that does not turn it off, and off in the test profile, where the tests call the use case
 * themselves (E06S7c-D12), as {@link ListingPublicReadConfigTest} holds the public read's switch. The raw values are
 * compared, so an env var set on the machine running the tests does not change the result.
 */
class ListingEvaluationConfigTest {

	private static final String ENABLED = "app.listing.evaluation.enabled";
	private static final String INTERVAL = "app.listing.evaluation.interval";

	@Test
	void baseProfile_evaluation_onEveryThirtySeconds() throws IOException {
		assertAll(
				() -> assertEquals("true", value("application.yml", ENABLED), ENABLED),
				() -> assertEquals("30s", value("application.yml", INTERVAL), INTERVAL));
	}

	@Test
	void testProfile_evaluation_off() throws IOException {
		assertEquals("false", value("application-test.yml", ENABLED));
	}

	private static String value(String name, String key) throws IOException {
		List<PropertySource<?>> sources = new YamlPropertySourceLoader().load(name, new ClassPathResource(name));
		return sources.stream()
				.map(source -> source.getProperty(key))
				.filter(Objects::nonNull)
				.map(String::valueOf)
				.findFirst()
				.orElse(null);
	}
}
