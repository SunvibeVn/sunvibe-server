package vn.sunvibe.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/**
 * What a deployed instance refuses at start-up (auth-email-access hardening spec 4.5, HS-13; SV-126, SV-099), on the real
 * configuration files. All but the two real starts leave out the environment of this machine. No assertion prints a
 * configured value.
 */
class DeployConfigGuardTest {

	private static final String DB_PASSWORD = "DB_PASSWORD";
	private static final List<String> COMMITTED_FILES = List.of("application-dev.yml", "application-test.yml");

	private String loggingSystemBefore;

	/** A start inside this JVM leaves the log levels of the other tests alone. */
	@BeforeEach
	void keepTheLoggingOfTheOtherTests() {
		loggingSystemBefore = System.getProperty(LoggingSystem.SYSTEM_PROPERTY);
		System.setProperty(LoggingSystem.SYSTEM_PROPERTY, LoggingSystem.NONE);
	}

	@AfterEach
	void restoreTheLogging() {
		if (loggingSystemBefore == null) {
			System.clearProperty(LoggingSystem.SYSTEM_PROPERTY);
		} else {
			System.setProperty(LoggingSystem.SYSTEM_PROPERTY, loggingSystemBefore);
		}
	}

	static List<String> keyVariables() {
		return List.copyOf(DeployConfigGuard.KEYS.values());
	}

	static List<String> requiredVariables() {
		List<String> required = new ArrayList<>(keyVariables());
		// Falls back to the acquisition key
		required.remove("LISTING_REPORT_HASH_KEY");
		required.add(DB_PASSWORD);
		return required;
	}

	// ==================== what starts ====================

	/** The values scripts/ops/test-env/gen-secrets.sh makes: random, in the same length and encoding. */
	@Test
	void ownValues_pass() throws IOException {
		check(generated(), "prod");
		check(generated());
		check(with(generated(), "LISTING_REPORT_HASH_KEY", randomKey(32)), "prod");
	}

	@ParameterizedTest
	@ValueSource(strings = { "dev", "test", "lan" })
	void localProfile_isNotChecked(String profile) throws IOException {
		check(Map.of(), profile);
	}

	/** A retired key only reads what it wrote, so a rotation away from any key can start. */
	@Test
	void retiredKey_anyEarlierKey_passes() throws IOException {
		check(with(generated(), "ID_CARD_CRYPTO_RETIRED_KEYS", committed("application-dev.yml", "app.crypto.id-card-key")),
				"prod");
	}

	// ==================== what is refused ====================

	@ParameterizedTest
	@MethodSource("requiredVariables")
	void missingOrBlankValue_refused_namesTheVariable(String variable) throws IOException {
		Map<String, Object> absent = generated();
		absent.remove(variable);

		for (Map<String, Object> variables : List.of(absent, with(generated(), variable, " "))) {
			for (String[] profiles : new String[][] { { "prod" }, {}, { "production" } }) {
				assertThatThrownBy(() -> check(variables, profiles)).isInstanceOf(IllegalStateException.class)
						.hasMessageContaining(variable + " (").hasMessageContaining("is not set");
			}
		}
	}

	/** The key of the listing reports follows the acquisition key, so only that one is named; set to nothing, it is. */
	@Test
	void reportKey_isNamedOnlyWhenItIsSet() {
		for (String acquisition : List.of("", " ")) {
			assertThatThrownBy(() -> check(with(generated(), "ACQUISITION_HASH_KEY", acquisition), "prod"))
					.hasMessageContaining("ACQUISITION_HASH_KEY (").hasMessageNotContaining("LISTING_REPORT_HASH_KEY");
		}
		Map<String, Object> absent = generated();
		absent.remove("ACQUISITION_HASH_KEY");
		assertThatThrownBy(() -> check(absent, "prod")).hasMessageNotContaining("LISTING_REPORT_HASH_KEY");
		assertThatThrownBy(() -> check(with(generated(), "LISTING_REPORT_HASH_KEY", ""), "prod"))
				.hasMessageContaining("LISTING_REPORT_HASH_KEY (").hasMessageNotContaining("ACQUISITION_HASH_KEY");
	}

	/** A template marks a value to fill in as {@code <...>}, like scripts/ops/test-env/gen-secrets.sh. */
	@ParameterizedTest
	@MethodSource("requiredVariables")
	void placeholderOfATemplate_refused_namesTheVariable(String variable) {
		assertThatThrownBy(() -> check(with(generated(), variable, "<generated>"), "prod"))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining(variable + " (")
				.hasMessageContaining("placeholder");
	}

	/** Every committed key is refused in every variable, whichever property the files hold it for. */
	@ParameterizedTest
	@MethodSource("keyVariables")
	void committedKey_refused_namesTheVariableOnly(String variable) throws IOException {
		for (String key : committedKeys()) {
			assertThatThrownBy(() -> check(with(generated(), variable, key), "prod"))
					.isInstanceOf(IllegalStateException.class).hasMessageContaining(variable + " (")
					.satisfies(refusal -> assertThat(refusal.getMessage().contains(key)).as("holds the value").isFalse());
		}
	}

	@Test
	void committedKey_refusedInEveryDeployedProfile() throws IOException {
		String key = committed("application-dev.yml", "app.jwt.secret");

		for (String[] profiles : new String[][] { {}, { "production" }, { "prod", "lan" } }) {
			assertThatThrownBy(() -> check(with(generated(), "JWT_SECRET", key), profiles))
					.isInstanceOf(IllegalStateException.class).hasMessageContaining("JWT_SECRET (");
		}
	}

	/** The same bytes in another spelling: without padding, with a line break, or with a sign too many. */
	@Test
	void committedKey_writtenAnotherWay_refused() throws IOException {
		String key = committed("application-dev.yml", "app.crypto.id-card-key");

		String signingKey = committed("application-dev.yml", "app.jwt.secret");
		for (String spelling : List.of(signingKey + "=", signingKey + "==")) {
			assertThatThrownBy(() -> check(with(generated(), "JWT_SECRET", spelling), "prod"))
					.isInstanceOf(IllegalStateException.class).hasMessageContaining("JWT_SECRET (");
		}
		for (String spelling : List.of(key.replace("=", ""), key.substring(0, 20) + "\n" + key.substring(20))) {
			assertThatThrownBy(() -> check(with(generated(), "ID_CARD_CRYPTO_KEY", spelling), "prod"))
					.isInstanceOf(IllegalStateException.class).hasMessageContaining("ID_CARD_CRYPTO_KEY (");
		}
	}

	/** One line for one cause: the report key that only follows the acquisition key is not named beside it. */
	@Test
	void committedAcquisitionKey_isNamedOnce() throws IOException {
		String key = committed("application-dev.yml", "app.acquisition.hash-key");

		assertThatThrownBy(() -> check(with(generated(), "ACQUISITION_HASH_KEY", key), "prod"))
				.hasMessageContaining("ACQUISITION_HASH_KEY (").hasMessageNotContaining("LISTING_REPORT_HASH_KEY");
	}

	@Test
	void databasePasswordOfDevelopment_refused() throws IOException {
		String password = committed("application-dev.yml", DeployConfigGuard.DB_PASSWORD_PROPERTY);

		assertThatThrownBy(() -> check(with(generated(), DB_PASSWORD, password), "prod"))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("DB_PASSWORD (")
				.satisfies(refusal -> assertThat(refusal.getMessage().contains(password)).as("holds the value").isFalse());
	}

	@ParameterizedTest
	@ValueSource(strings = { "dev", "test" })
	void prodWithALocalProfile_refused(String local) {
		assertThatThrownBy(() -> check(generated(), "prod", local)).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("SPRING_PROFILES_ACTIVE");
	}

	/** An operator sees all of them at once, not one for each start. */
	@Test
	void severalProblems_oneMessage() {
		assertThatThrownBy(() -> check(Map.of(), "prod")).satisfies(refusal -> assertThat(refusal.getMessage())
				.contains(requiredVariables()));
	}

	// ==================== one value for one variable ====================

	/** Any two of them: each names both and holds neither value. */
	@Test
	void oneValueInTwoVariables_refused_namesBoth() throws IOException {
		List<String> variables = new ArrayList<>(keyVariables());
		variables.addAll(List.of(DB_PASSWORD, "LISTING_READ_SERVICE_KEY", "LISTING_READ_SERVICE_KEY_NEXT", "MAIL_PASSWORD",
				"ID_CARD_CRYPTO_RETIRED_KEYS", "ID_CARD_CRYPTO_RETIRED_INDEX_KEYS", "LISTING_PAGE_SIGNAL_PRIVATE_KEY"));
		for (String first : variables) {
			for (String second : variables.subList(variables.indexOf(first) + 1, variables.size())) {
				if (first.equals("ACQUISITION_HASH_KEY") && second.equals("LISTING_REPORT_HASH_KEY")) {
					continue;
				}
				String shared = randomKey(32);
				assertThatThrownBy(() -> check(with(with(generated(), first, shared), second, shared), "prod"))
						.as(first + " and " + second).isInstanceOf(IllegalStateException.class)
						.hasMessageContaining(first + " (").hasMessageContaining(second + " (")
						.hasMessageContaining("the same value")
						.satisfies(refusal -> assertThat(refusal.getMessage().contains(shared)).as("holds the value").isFalse());
			}
		}
	}

	/** The bytes count, not how they are written. */
	@Test
	void oneKeyWrittenInTwoWays_refused() throws IOException {
		byte[] shared = random(32);
		String key = Base64.getEncoder().encodeToString(shared);

		assertThatThrownBy(() -> check(with(with(generated(), "JWT_SECRET", key), "ACQUISITION_HASH_KEY",
				key.replace("=", "")), "prod")).hasMessageContaining("JWT_SECRET (").hasMessageContaining("ACQUISITION_HASH_KEY (");

		String password = HexFormat.of().formatHex(random(24));
		assertThatThrownBy(() -> check(with(with(generated(), DB_PASSWORD, password), "JWT_SECRET",
				Base64.getEncoder().encodeToString(password.getBytes(StandardCharsets.UTF_8))), "prod"))
				.as("a key made of the password").hasMessageContaining("JWT_SECRET (").hasMessageContaining("DB_PASSWORD (");
	}

	/** A password and a service key are text, so two of them can be equal without being a key of anything. */
	@Test
	void oneTextInTwoVariables_refused() throws IOException {
		String shared = "a text that is no key: " + randomKey(32);

		assertThatThrownBy(() -> check(with(with(generated(), DB_PASSWORD, shared), "LISTING_READ_SERVICE_KEY", shared),
				"prod")).hasMessageContaining("DB_PASSWORD (").hasMessageContaining("LISTING_READ_SERVICE_KEY (")
				.hasMessageContaining("the same value");
	}

	@Test
	void anyRetiredKeyOfAList_equalToAnotherSecret_refused() throws IOException {
		String shared = randomKey(32);

		assertThatThrownBy(() -> check(with(with(generated(), "JWT_SECRET", shared), "ID_CARD_CRYPTO_RETIRED_KEYS",
				randomKey(32) + ", " + shared), "prod")).hasMessageContaining("JWT_SECRET (")
				.hasMessageContaining("ID_CARD_CRYPTO_RETIRED_KEYS (");
	}

	/** The lists are read like that by the application too: a blank between commas counts for nothing. */
	@Test
	void retiredListsWithBlankEntries_pass() throws IOException {
		check(with(with(generated(), "ID_CARD_CRYPTO_RETIRED_KEYS", " , " + randomKey(32) + ", "),
				"ID_CARD_CRYPTO_RETIRED_INDEX_KEYS", "," + randomKey(32) + ",," + randomKey(32) + " , "), "prod");
	}

	/** White space around a text does not make it another secret. */
	@Test
	void oneTextWithWhiteSpaceAround_refused() throws IOException {
		String shared = randomKey(32);

		assertThatThrownBy(() -> check(with(with(generated(), "JWT_SECRET", shared), "MAIL_PASSWORD", shared + " \n"),
				"prod")).hasMessageContaining("JWT_SECRET (").hasMessageContaining("MAIL_PASSWORD (");
	}

	/** Each its own: the values of a rotation, the current and the next service key among them. */
	@Test
	void ownOptionalValues_pass() throws IOException {
		Map<String, Object> variables = with(with(generated(), "LISTING_READ_SERVICE_KEY", randomKey(32)),
				"LISTING_READ_SERVICE_KEY_NEXT", randomKey(32));
		variables = with(with(variables, "MAIL_PASSWORD", "mail"), "ID_CARD_CRYPTO_RETIRED_KEYS",
				randomKey(32) + "," + randomKey(32));
		check(with(variables, "ID_CARD_CRYPTO_RETIRED_INDEX_KEYS", randomKey(32)), "prod");
		check(with(with(with(generated(), "LISTING_READ_SERVICE_KEY", ""), "LISTING_READ_SERVICE_KEY_NEXT", ""),
				"MAIL_PASSWORD", ""), "prod");
	}

	/** Two equal texts that are also a key are found twice, and named once. */
	@Test
	void oneValueInAKeyAndTwoTexts_isNamedInOneLine() throws IOException {
		String shared = randomKey(32);

		assertThatThrownBy(() -> check(with(with(with(generated(), "JWT_SECRET", shared), DB_PASSWORD, shared),
				"LISTING_READ_SERVICE_KEY", shared), "prod")).satisfies(refusal -> assertThat(refusal.getMessage())
						.contains("JWT_SECRET (", "DB_PASSWORD (", "LISTING_READ_SERVICE_KEY (").containsOnlyOnce("the same value"));
	}

	/** One line for one value, whatever the number of variables that hold it. */
	@Test
	void oneValueInThreeVariables_isNamedInOneLine() throws IOException {
		String shared = randomKey(32);

		assertThatThrownBy(() -> check(with(with(with(generated(), "JWT_SECRET", shared), "AUTH_OTP_HASH_KEY", shared),
				"ID_CARD_CRYPTO_KEY", shared), "prod")).satisfies(refusal -> assertThat(refusal.getMessage())
						.contains("JWT_SECRET (", "AUTH_OTP_HASH_KEY (", "ID_CARD_CRYPTO_KEY (").containsOnlyOnce("the same value"));
	}

	/** The key of the listing reports is the acquisition key unless it is set, so writing that key out is the same. */
	@Test
	void reportKeyEqualToTheAcquisitionKey_passes() throws IOException {
		String shared = randomKey(32);

		for (String spelling : List.of(shared, shared.replace("=", ""))) {
			assertThatCode(() -> check(with(with(generated(), "ACQUISITION_HASH_KEY", shared), "LISTING_REPORT_HASH_KEY",
					spelling), "prod")).doesNotThrowAnyException();
		}
	}

	/** Then the shared value is named for the variable an operator set. */
	@Test
	void acquisitionKeyEqualToAnother_reportKeyThatFollowsItIsNotNamed() throws IOException {
		String shared = randomKey(32);

		assertThatThrownBy(() -> check(with(with(generated(), "JWT_SECRET", shared), "ACQUISITION_HASH_KEY", shared), "prod"))
				.hasMessageContaining("JWT_SECRET (").hasMessageContaining("ACQUISITION_HASH_KEY (")
				.hasMessageNotContaining("LISTING_REPORT_HASH_KEY");
	}

	/** A value that is missing is named as missing, not as one that others share. */
	@Test
	void missingValues_areNotCalledTheSame() {
		assertThatThrownBy(() -> check(Map.of(), "prod")).hasMessageNotContaining("the same value");
	}

	/** The start of a workstation and of a test may share what it likes. */
	@ParameterizedTest
	@ValueSource(strings = { "dev", "test", "lan" })
	void oneValueInTwoVariables_localProfile_isNotChecked(String profile) {
		String shared = randomKey(32);

		assertThatCode(() -> check(with(with(generated(), "JWT_SECRET", shared), "ACQUISITION_HASH_KEY", shared), profile))
				.doesNotThrowAnyException();
	}

	// ==================== the lists are complete ====================

	/** A key added to one of the two files, or changed there, needs its fingerprint in the guard. */
	@Test
	void fingerprints_coverEveryCommittedKey() throws IOException {
		for (String file : COMMITTED_FILES) {
			for (String property : DeployConfigGuard.KEYS.keySet()) {
				String key = committed(file, property);
				if (property.equals(DeployConfigGuard.REPORT_KEY_PROPERTY) && key == null) {
					continue;
				}
				assertThat(key == null).as(property + " is absent in " + file).isFalse();
				assertThat(DeployConfigGuard.COMMITTED_KEYS.contains(DeployConfigGuard.keyFingerprint(key)))
						.as(property + " of " + file + " has its fingerprint").isTrue();
			}
		}
		String password = committed("application-dev.yml", DeployConfigGuard.DB_PASSWORD_PROPERTY);
		assertThat(DeployConfigGuard.COMMITTED_PASSWORDS
				.contains(DeployConfigGuard.sha256(password.getBytes(StandardCharsets.UTF_8)))).isTrue();
	}

	/** A key the application gains is either checked by the guard or optional, with an empty default. */
	@Test
	void guardedProperties_coverEveryKeyWithoutADefault() throws IOException {
		for (PropertySource<?> source : load("application.yml")) {
			for (String name : ((EnumerablePropertySource<?>) source).getPropertyNames()) {
				String raw = String.valueOf(source.getProperty(name));
				if (name.matches(".*(key|secret)$") && raw.startsWith("${") && !raw.endsWith(":}")) {
					assertThat(DeployConfigGuard.KEYS).as(name).containsKey(name);
				}
			}
		}
	}

	// ==================== a real start ====================

	/** Registered, and before any bean: the configuration class below would fail otherwise. */
	@Test
	void start_committedKey_stopsBeforeAnyBean() throws IOException {
		String key = committed("application-dev.yml", "app.jwt.secret");

		assertThatThrownBy(() -> start(with(generated(), "JWT_SECRET", key), BeanThatFails.class))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("JWT_SECRET (app.jwt.secret)")
				.satisfies(refusal -> assertThat(refusal.getMessage().contains(key)).as("holds the value").isFalse());
	}

	@Test
	void start_ownValues_starts() {
		assertThatCode(() -> start(generated(), Nothing.class).close()).doesNotThrowAnyException();
	}

	@Configuration(proxyBeanMethods = false)
	static class Nothing {
	}

	@Configuration(proxyBeanMethods = false)
	static class BeanThatFails {

		BeanThatFails() {
			throw new UnsupportedOperationException("a bean was created");
		}
	}

	private static ConfigurableApplicationContext start(Map<String, Object> variables, Class<?> configuration) {
		SpringApplication application = new SpringApplication(configuration);
		application.setWebApplicationType(WebApplicationType.NONE);
		application.setRegisterShutdownHook(false);
		List<String> arguments = new ArrayList<>(List.of("--spring.profiles.active=prod"));
		variables.forEach((name, value) -> arguments.add("--" + name + "=" + value));
		return application.run(arguments.toArray(String[]::new));
	}

	private static void check(Map<String, Object> variables, String... profiles) throws IOException {
		DeployConfigGuard.check(environment(variables, profiles));
	}

	/** The files as Spring Boot orders them, over the given variables only. */
	private static StandardEnvironment environment(Map<String, Object> variables, String... profiles) throws IOException {
		StandardEnvironment environment = new StandardEnvironment() {
			@Override
			protected void customizePropertySources(MutablePropertySources sources) {
				// Without the variables and the system properties of this machine
			}
		};
		environment.setActiveProfiles(profiles);
		environment.getPropertySources().addLast(new MapPropertySource("variables", variables));
		for (String profile : List.of(profiles).reversed()) {
			String file = "application-" + profile + ".yml";
			if (new ClassPathResource(file).exists()) {
				load(file).forEach(environment.getPropertySources()::addLast);
			}
		}
		load("application.yml").forEach(environment.getPropertySources()::addLast);
		return environment;
	}

	private static List<PropertySource<?>> load(String file) throws IOException {
		return new YamlPropertySourceLoader().load(file, new ClassPathResource(file));
	}

	/** What the file holds for the property when no variable is set; null when it holds nothing. */
	private static String committed(String file, String property) throws IOException {
		StandardEnvironment onlyTheFile = new StandardEnvironment() {
			@Override
			protected void customizePropertySources(MutablePropertySources sources) {
				// Without the variables of this machine
			}
		};
		load(file).forEach(onlyTheFile.getPropertySources()::addLast);
		return onlyTheFile.getProperty(property);
	}

	private static List<String> committedKeys() throws IOException {
		List<String> keys = new ArrayList<>();
		for (String file : COMMITTED_FILES) {
			for (String property : DeployConfigGuard.KEYS.keySet()) {
				String key = committed(file, property);
				if (key != null) {
					keys.add(key);
				}
			}
		}
		return keys;
	}

	private static Map<String, Object> generated() {
		Map<String, Object> variables = new HashMap<>();
		variables.put("JWT_SECRET", randomKey(64));
		for (String name : List.of("AUTH_OTP_HASH_KEY", "ACQUISITION_HASH_KEY", "ID_CARD_CRYPTO_KEY",
				"ID_CARD_CRYPTO_INDEX_KEY")) {
			variables.put(name, randomKey(32));
		}
		variables.put(DB_PASSWORD, HexFormat.of().formatHex(random(24)));
		return variables;
	}

	private static Map<String, Object> with(Map<String, Object> variables, String name, String value) {
		Map<String, Object> changed = new HashMap<>(variables);
		changed.put(name, value);
		return changed;
	}

	private static String randomKey(int bytes) {
		return Base64.getEncoder().encodeToString(random(bytes));
	}

	private static byte[] random(int bytes) {
		byte[] value = new byte[bytes];
		new SecureRandom().nextBytes(value);
		return value;
	}
}
