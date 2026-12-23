package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

/** SV-444: sixty group saves a minute for each user, in every profile but the one of the tests. */
class SurveyChecklistSaveLimitConfigTest {

	private static final String LIMIT = "app.survey.checklist.saves-per-minute";

	@Test
	void application_sixtySavesAMinute() throws IOException {
		assertEquals("60", String.valueOf(read("application.yml")));
	}

	@ParameterizedTest
	@ValueSource(strings = { "application-dev.yml", "application-lan.yml", "application-prod.yml" })
	void profile_doesNotChangeTheLimit(String file) throws IOException {
		assertNull(read(file));
	}

	private static Object read(String file) throws IOException {
		return new YamlPropertySourceLoader().load(file, new ClassPathResource(file)).stream()
				.map(source -> source.getProperty(LIMIT)).filter(value -> value != null).findFirst().orElse(null);
	}
}
