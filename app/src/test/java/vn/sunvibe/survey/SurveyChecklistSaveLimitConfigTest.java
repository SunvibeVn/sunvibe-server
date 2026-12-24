package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

/**
 * SV-444, SV-452: sixty group saves a minute for each user, four in progress, and three seconds for a held row; only the
 * tests have more.
 */
class SurveyChecklistSaveLimitConfigTest {

	private static final String LIMIT = "app.survey.checklist.saves-per-minute";
	private static final String IN_PROGRESS = "app.survey.checklist.saves-in-progress";
	private static final String LOCK_WAIT = "app.survey.checklist.save-lock-wait";
	private static final String BOUND = "app.survey.checklist.save-bound";

	@Test
	void application_sixtySavesAMinute_fourInProgress_threeSecondsForAHeldRow_tenForAll() throws IOException {
		assertEquals("60", String.valueOf(read("application.yml", LIMIT)));
		assertEquals("4", String.valueOf(read("application.yml", IN_PROGRESS)));
		assertEquals("3s", String.valueOf(read("application.yml", LOCK_WAIT)));
		assertEquals("10s", String.valueOf(read("application.yml", BOUND)));
	}

	@ParameterizedTest
	@ValueSource(strings = { "application-dev.yml", "application-lan.yml", "application-prod.yml" })
	void profile_doesNotChangeTheLimit(String file) throws IOException {
		assertNull(read(file, LIMIT));
		assertNull(read(file, IN_PROGRESS));
		assertNull(read(file, LOCK_WAIT));
		assertNull(read(file, BOUND));
	}

	private static Object read(String file, String key) throws IOException {
		return new YamlPropertySourceLoader().load(file, new ClassPathResource(file)).stream()
				.map(source -> source.getProperty(key)).filter(value -> value != null).findFirst().orElse(null);
	}
}
