package vn.sunvibe.config;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Profiles;

/**
 * Refuses to start a deployed instance with a secret that is not its own (auth-email-access hardening spec 4.5, H-7;
 * SV-126, SV-099): every key and the database password must be set, and none may be a value this repository holds for
 * development or tests. A deployed instance has the profile {@code prod}, or none of {@code dev}, {@code test} and
 * {@code lan}, so a missing or misspelled profile is checked too. {@code prod} never runs together with {@code dev} or
 * {@code test}, whose files hold those values.
 * <p>
 * Listed in {@code META-INF/spring.factories}: it runs as soon as the configuration is read, before any bean and before
 * Flyway. A message names the variable and the property, never a value. The retired ID card keys are not compared: they
 * only read what an earlier key wrote, and a rotation away from any key needs them.
 */
public class DeployConfigGuard implements ApplicationListener<ApplicationEnvironmentPreparedEvent> {

	static final String DB_PASSWORD_PROPERTY = "spring.datasource.password";
	static final String ACQUISITION_KEY_PROPERTY = "app.acquisition.hash-key";
	static final String REPORT_KEY_PROPERTY = "app.listing.report.hash-key";

	/** Property to variable, in the order a message lists them. Each holds a base64 key. */
	static final Map<String, String> KEYS = keys();

	/**
	 * SHA-256 of the decoded bytes of every key in {@code application-dev.yml} and {@code application-test.yml}, and of
	 * an earlier signing key. {@code DeployConfigGuardTest} reads both files and is red
	 * when one of their keys is missing here.
	 */
	static final Set<String> COMMITTED_KEYS = Set.of(
			"bc948b1e972c3cf56aa479ed8db570a01185a160280bbed2c6b41458d6e2af81",
			"1696dff96e39e4e44843652d073cd04c1287db2f211fa85d4415f398fa597274",
			"6555d74c93f0942036db4b4a6a0f26e1bfc023e28a775a7cc763be085b04d604",
			"cf09304a6af75817b97f17a58a8b4afee5437a3097e424dcf2a5e4c301809101",
			"56433391a8aa6d14b166ba3a9b682a530a5cc3aaef03727d23f6b09063d5ec61",
			"aca13ad9210e73dee49e6621e98b6ae0ec5cf80330da961aaf7664c4eaa4e09e",
			"7e4b5fec78be9da833b05ea7469053de7c8219aaf84014670b3cba28d10bbb24");

	/** SHA-256 of the text of the database password in {@code application-dev.yml}. */
	static final Set<String> COMMITTED_PASSWORDS = Set.of(
			"ef797c8118f02dfb649607dd5d3f8c7623048c9c063d532cc95c5ed7a898a64f");

	@Override
	public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
		check(event.getEnvironment());
	}

	static void check(ConfigurableEnvironment environment) {
		boolean prod = environment.acceptsProfiles(Profiles.of("prod"));
		if (!prod && environment.acceptsProfiles(Profiles.of("dev | test | lan"))) {
			return;
		}
		List<String> problems = new ArrayList<>();
		if (prod && environment.acceptsProfiles(Profiles.of("dev | test"))) {
			problems.add("the profile prod never runs together with dev or test (SPRING_PROFILES_ACTIVE)");
		}
		// As the application reads them: a placeholder without a value stays as its own text
		Binder binder = Binder.get(environment);
		KEYS.forEach((property, variable) -> {
			String value = value(binder, property);
			if (value == null) {
				problems.add(named(variable, property) + " is not set");
			} else if (COMMITTED_KEYS.contains(keyFingerprint(value)) && !isFallback(binder, property, value)) {
				problems.add(named(variable, property) + " is a value of this repository for development or tests");
			}
		});
		String password = value(binder, DB_PASSWORD_PROPERTY);
		if (password == null) {
			problems.add(named("DB_PASSWORD", DB_PASSWORD_PROPERTY) + " is not set");
		} else if (COMMITTED_PASSWORDS.contains(sha256(password.getBytes(StandardCharsets.UTF_8)))) {
			problems.add(named("DB_PASSWORD", DB_PASSWORD_PROPERTY) + " is the value of this repository for development");
		}
		if (!problems.isEmpty()) {
			throw new IllegalStateException("The API does not start with this configuration: "
					+ String.join("; ", problems) + ".");
		}
	}

	/** The key of the listing reports is the acquisition key unless set: that key is named once, under its own name. */
	private static boolean isFallback(Binder binder, String property, String value) {
		return property.equals(REPORT_KEY_PROPERTY) && value.equals(value(binder, ACQUISITION_KEY_PROPERTY));
	}

	/** Null when it is absent, blank or a placeholder nothing resolved. */
	private static String value(Binder binder, String property) {
		String value = binder.bind(property, String.class).orElse("");
		return value.isBlank() || value.contains("${") ? null : value;
	}

	/** Of the decoded bytes, so another spelling of the same key is the same key; empty when the text is not base64. */
	static String keyFingerprint(String value) {
		try {
			return sha256(Base64.getMimeDecoder().decode(value));
		} catch (IllegalArgumentException notBase64) {
			// Its consumer refuses it at start-up
			return "";
		}
	}

	static String sha256(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 is part of every Java platform", e);
		}
	}

	private static String named(String variable, String property) {
		return variable + " (" + property + ")";
	}

	private static Map<String, String> keys() {
		Map<String, String> keys = new LinkedHashMap<>();
		keys.put("app.jwt.secret", "JWT_SECRET");
		keys.put("app.auth.otp-hash-key", "AUTH_OTP_HASH_KEY");
		keys.put("app.crypto.id-card-key", "ID_CARD_CRYPTO_KEY");
		keys.put("app.crypto.id-card-index-key", "ID_CARD_CRYPTO_INDEX_KEY");
		keys.put(ACQUISITION_KEY_PROPERTY, "ACQUISITION_HASH_KEY");
		keys.put(REPORT_KEY_PROPERTY, "LISTING_REPORT_HASH_KEY");
		return keys;
	}
}
