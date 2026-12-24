package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * The switch of the notices of new work as shipped (acquisition-owner-lead-queue-ui DS-D13): off unless the environment
 * turns it on, in every profile. The raw values are compared, as in {@link OwnerIntakeEnabledConfigTest}.
 */
class WorkNoticeEnabledConfigTest {

	private static final String PREFIX = "app.acquisition.work-notice.";

	@Test
	void switch_shippedValue_isOff() throws IOException {
		assertEquals("${ACQUISITION_WORK_NOTICE_ENABLED:false}", value("application.yml", "enabled"));
		assertEquals("120", value("application.yml", "max-per-day"));
		for (String profile : List.of("dev", "test", "lan", "prod")) {
			assertNull(value("application-" + profile + ".yml", "enabled"), profile);
		}
	}

	/** No test context meets a run it did not start. */
	@Test
	void testProfile_hasNoSchedule() throws IOException {
		assertEquals("-", value("application-test.yml", "cron"));
	}

	private static String value(String name, String key) throws IOException {
		List<PropertySource<?>> sources = new YamlPropertySourceLoader().load(name, new ClassPathResource(name));
		return sources.stream()
				.map(source -> source.getProperty(PREFIX + key))
				.filter(Objects::nonNull)
				.map(String::valueOf)
				.findFirst()
				.orElse(null);
	}
}
