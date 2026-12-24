package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

/** SV-444: sixty group saves a minute for each user and four in progress; only the tests have more in a minute. */
class SurveyChecklistSaveLimitConfigTest {

	private static final String LIMIT = "app.survey.checklist.saves-per-minute";
	private static final String IN_PROGRESS = "app.survey.checklist.saves-in-progress";

	@Test
	void application_sixtySavesAMinute_fourInProgress() throws IOException {
		assertEquals("60", String.valueOf(read("application.yml", LIMIT)));
		assertEquals("4", String.valueOf(read("application.yml", IN_PROGRESS)));
	}

	@ParameterizedTest
	@ValueSource(strings = { "application-dev.yml", "application-lan.yml", "application-prod.yml" })
	void profile_doesNotChangeTheLimit(String file) throws IOException {
		assertNull(read(file, LIMIT));
		assertNull(read(file, IN_PROGRESS));
	}

	private static Object read(String file, String key) throws IOException {
		return new YamlPropertySourceLoader().load(file, new ClassPathResource(file)).stream()
				.map(source -> source.getProperty(key)).filter(value -> value != null).findFirst().orElse(null);
	}
}
