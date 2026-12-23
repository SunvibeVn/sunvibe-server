package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.ClassPathResource;

/**
 * Guards ADR-002: secrets come only from env vars. The base profile (used by prod) must hold
 * placeholders without defaults, so it never falls back to a committed value. Assertions never
 * print the configured value.
 */
class ConfigSecretsGuardTest {

	private static final String MAIL_USERNAME = "spring.mail.username";
	private static final String MAIL_PASSWORD = "spring.mail.password";
	private static final String JWT_SECRET = "app.jwt.secret";
	private static final String ACQUISITION_HASH_KEY = "app.acquisition.hash-key";
	private static final String OTP_HASH_KEY = "app.auth.otp-hash-key";

	private static final String DB_PASSWORD = "spring.datasource.password";
	private static final String LOG_LEVEL = "logging.level.vn.sunvibe";

	private static final Map<String, String> BASE_PLACEHOLDERS = Map.of(
			MAIL_USERNAME, "${MAIL_USERNAME}",
			MAIL_PASSWORD, "${MAIL_PASSWORD}",
			JWT_SECRET, "${JWT_SECRET}",
			ACQUISITION_HASH_KEY, "${ACQUISITION_HASH_KEY}",
			OTP_HASH_KEY, "${AUTH_OTP_HASH_KEY}");

	@Test
	void baseProfile_defaultServerPort_is8081() throws IOException {
		assertEquals("${SERVER_PORT:8081}", rawValue(load("application.yml"), "server.port"));
	}

	@Test
	void baseProfile_hibernateDdlAuto_isValidate() throws IOException {
		assertEquals("validate", rawValue(load("application.yml"), "spring.jpa.hibernate.ddl-auto"));
	}

	@Test
	void baseProfile_secretKeys_arePlaceholdersWithoutDefaults() throws IOException {
		List<PropertySource<?>> base = load("application.yml");

		BASE_PLACEHOLDERS.forEach((key, expected) -> {
			Object raw = rawValue(base, key);
			assertTrue(expected.equals(String.valueOf(raw)), key + " must be the " + expected + " placeholder");
		});
	}

	@Test
	void baseProfile_envVarsAbsent_failsToResolve() throws IOException {
		// Strict resolution, as @Value does. Built from the yml only (no system environment),
		// so a developer's own env vars cannot hide a failure.
		PropertySourcesPropertyResolver resolver = resolver(load("application.yml"));

		BASE_PLACEHOLDERS.keySet().forEach(key -> assertThrows(IllegalArgumentException.class,
				() -> resolver.getProperty(key), key + " must not resolve without its env var"));
	}

	/** auth-email-access hardening spec 4.5, HS-13 (SV-099): only the dev profile knows a database password. */
	@Test
	void databasePassword_hasADefaultInTheDevProfileOnly() throws IOException {
		assertTrue("${DB_PASSWORD}".equals(rawValue(load("application.yml"), DB_PASSWORD)),
				DB_PASSWORD + " must be a placeholder without a default");
		assertNull(rawValue(load("application-prod.yml"), DB_PASSWORD));
		assertTrue(String.valueOf(rawValue(load("application-dev.yml"), DB_PASSWORD)).startsWith("${DB_PASSWORD:"),
				"the dev profile must resolve without the variable");
		assertEquals("", rawValue(load("application-test.yml"), DB_PASSWORD), "the H2 database has none");
	}

	/** SV-099: the application logs at INFO, and in more detail only on a developer's machine and in the tests. */
	@Test
	void applicationLogLevel_isInfo_debugOnlyForDevAndTest() throws IOException {
		assertEquals("INFO", rawValue(load("application.yml"), LOG_LEVEL));
		assertNull(rawValue(load("application-prod.yml"), LOG_LEVEL));
		assertEquals("DEBUG", rawValue(load("application-dev.yml"), LOG_LEVEL));
		assertEquals("DEBUG", rawValue(load("application-test.yml"), LOG_LEVEL));
	}

	/** survey-media spec 5.1, ADR-002: the R2 credentials come only from env vars; no profile commits a value. */
	@Test
	void mediaS3Credentials_comeOnlyFromEnv() throws IOException {
		Map<String, String> credentials = Map.of(
				"app.survey.media.s3.access-key-id", "${SURVEY_MEDIA_S3_ACCESS_KEY_ID:}",
				"app.survey.media.s3.secret-access-key", "${SURVEY_MEDIA_S3_SECRET_ACCESS_KEY:}");
		List<PropertySource<?>> base = load("application.yml");

		credentials.forEach((key, placeholder) -> assertEquals(placeholder, String.valueOf(rawValue(base, key)),
				key + " must be the " + placeholder + " placeholder"));
		for (String profile : List.of("application-prod.yml", "application-dev.yml", "application-test.yml",
				"application-lan.yml")) {
			List<PropertySource<?>> sources = load(profile);
			credentials.keySet().forEach(key -> assertNull(rawValue(sources, key), key + " must not be in " + profile));
		}
	}

	@Test
	void prodProfile_secretKeys_areNotOverridden() throws IOException {
		List<PropertySource<?>> prod = load("application-prod.yml");

		BASE_PLACEHOLDERS.keySet().forEach(key -> assertNull(rawValue(prod, key),
				key + " must come from application.yml (env var), not application-prod.yml"));
	}

	@Test
	void testProfile_noEnvVars_resolvesEverySecret() throws IOException {
		PropertySourcesPropertyResolver resolver = resolver(load("application-test.yml"), load("application.yml"));

		BASE_PLACEHOLDERS.keySet().forEach(key -> {
			String value = assertDoesNotThrow(() -> resolver.getProperty(key), key + " must resolve in the test profile");
			assertNotNull(value, key + " must be set in the test profile");
			assertFalse(value.isBlank(), key + " must not be blank in the test profile");
		});
		assertBase64(JWT_SECRET, resolver.getProperty(JWT_SECRET), "test");
		assertBase64(ACQUISITION_HASH_KEY, resolver.getProperty(ACQUISITION_HASH_KEY), "test");
		assertBase64(OTP_HASH_KEY, resolver.getProperty(OTP_HASH_KEY), "test");
	}

	@Test
	void devProfile_noEnvVars_resolvesEverySecret() throws IOException {
		PropertySourcesPropertyResolver resolver = resolver(load("application-dev.yml"), load("application.yml"));

		BASE_PLACEHOLDERS.keySet().forEach(key -> assertDoesNotThrow(() -> resolver.getProperty(key),
				key + " must resolve in the dev profile"));
		// No committed mailbox: dev mail credentials come only from env vars
		assertTrue(resolver.getProperty(MAIL_USERNAME).isEmpty(), MAIL_USERNAME + " must default to empty in dev");
		assertTrue(resolver.getProperty(MAIL_PASSWORD).isEmpty(), MAIL_PASSWORD + " must default to empty in dev");
		assertBase64(JWT_SECRET, resolver.getProperty(JWT_SECRET), "dev");
		assertBase64(ACQUISITION_HASH_KEY, resolver.getProperty(ACQUISITION_HASH_KEY), "dev");
		assertBase64(OTP_HASH_KEY, resolver.getProperty(OTP_HASH_KEY), "dev");
	}

	/** The secret is base64-decoded by its consumer (JWT HS256, the consent hasher) and needs at least 256 bits. */
	private static void assertBase64(String name, String secret, String profile) {
		assertNotNull(secret, name + " must be set in the " + profile + " profile");
		byte[] key;
		try {
			key = Base64.getDecoder().decode(secret);
		} catch (IllegalArgumentException e) {
			// The decoder message would quote part of the key
			key = fail(name + " must be base64 in the " + profile + " profile");
		}
		assertTrue(key.length >= 32, name + " must be at least 256 bits in the " + profile + " profile");
	}

	private static List<PropertySource<?>> load(String name) throws IOException {
		return new YamlPropertySourceLoader().load(name, new ClassPathResource(name));
	}

	private static Object rawValue(List<PropertySource<?>> sources, String key) {
		return sources.stream()
				.map(source -> source.getProperty(key))
				.filter(Objects::nonNull)
				.findFirst()
				.orElse(null);
	}

	/** Earlier lists win, like a profile file over application.yml. */
	@SafeVarargs
	private static PropertySourcesPropertyResolver resolver(List<PropertySource<?>>... sourceLists) {
		MutablePropertySources sources = new MutablePropertySources();
		for (List<PropertySource<?>> list : sourceLists) {
			list.forEach(sources::addLast);
		}
		return new PropertySourcesPropertyResolver(sources);
	}
}
