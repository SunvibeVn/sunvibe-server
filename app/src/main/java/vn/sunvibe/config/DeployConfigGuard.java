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
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Profiles;

/**
 * Refuses to start a deployed instance with a secret that is not its own (auth-email-access hardening spec 4.5, H-7;
 * SV-126, SV-099): every key and the database password must be set, and none may be a value this repository holds for
 * development or tests. No two of them hold the same value, except that the key of the listing reports is the acquisition
 * key unless it is set; a retired ID card key, the service keys, the private key of the page signal, the mail password and
 * the secret key and purge token of the public photo store are compared too where they are set.
 * A deployed instance has the profile {@code prod}, or none of {@code dev}, {@code test} and
 * {@code lan}, so a missing or misspelled profile is checked too. {@code prod} never runs together with {@code dev} or
 * {@code test}, whose files hold those values.
 * <p>
 * Listed in {@code META-INF/spring.factories}: it runs as soon as the configuration is read, before any bean and before
 * Flyway. A message names the variable and the property, never a value. A retired ID card key may be a value of this
 * repository: it only reads what it wrote, and a rotation needs it.
 */
public class DeployConfigGuard implements ApplicationListener<ApplicationEnvironmentPreparedEvent> {

	static final String DB_PASSWORD_PROPERTY = "spring.datasource.password";
	static final String ACQUISITION_KEY_PROPERTY = "app.acquisition.hash-key";
	static final String REPORT_KEY_PROPERTY = "app.listing.report.hash-key";

	/** Lists of keys, compared where they are set. */
	private static final Map<String, String> RETIRED_KEYS = Map.of(
			"app.crypto.id-card-retired-keys", "ID_CARD_CRYPTO_RETIRED_KEYS",
			"app.crypto.id-card-retired-index-keys", "ID_CARD_CRYPTO_RETIRED_INDEX_KEYS");

	/** Secrets that are text, compared where they are set. The next service key replaces the current one, so they differ. */
	private static final Map<String, String> TEXTS = Map.of(
			DB_PASSWORD_PROPERTY, "DB_PASSWORD",
			"spring.mail.password", "MAIL_PASSWORD",
			"app.security.rate-limit.service-keys.current", "LISTING_READ_SERVICE_KEY",
			"app.security.rate-limit.service-keys.next", "LISTING_READ_SERVICE_KEY_NEXT",
			"app.listing.page-signal.private-key", "LISTING_PAGE_SIGNAL_PRIVATE_KEY",
			"app.listing.public-media.s3.secret-access-key", "LISTING_PUBLIC_MEDIA_S3_SECRET_ACCESS_KEY",
			"app.listing.public-media.cloudflare.purge-token", "LISTING_PUBLIC_MEDIA_PURGE_TOKEN");

	private static final String NOT_SET = " is not set, or holds a placeholder";

	/** Property to variable, in the order a message lists the faults of one variable. Each holds a base64 key. */
	static final Map<String, String> KEYS = keys();

	/**
	 * SHA-256 of the decoded bytes of every key in {@code application-dev.yml} and {@code application-test.yml}, and of
	 * keys no environment may use. {@code DeployConfigGuardTest} reads both files and is red when one of their keys is missing
	 * here.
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
		// The variables that hold a value, by its fingerprint
		Map<String, Set<String>> holders = new TreeMap<>();
		KEYS.forEach((property, variable) -> {
			String value = value(binder, property);
			if (property.equals(REPORT_KEY_PROPERTY)
					&& Objects.equals(value, value(binder, ACQUISITION_KEY_PROPERTY))) {
				// It is the acquisition key unless set, and that key is named under its own name
				return;
			}
			if (value == null) {
				problems.add(named(variable, property) + NOT_SET);
				return;
			}
			String fingerprint = keyFingerprint(value);
			if (fingerprint.isEmpty()) {
				problems.add(named(variable, property) + " is not base64");
			} else if (COMMITTED_KEYS.contains(fingerprint)) {
				problems.add(named(variable, property) + " is a value of this repository for development or tests");
			} else if (!property.equals(REPORT_KEY_PROPERTY)
					|| !fingerprint.equals(keyFingerprint(binder, ACQUISITION_KEY_PROPERTY))) {
				hold(holders, fingerprint, named(variable, property));
			}
		});
		String password = value(binder, DB_PASSWORD_PROPERTY);
		if (password == null) {
			problems.add(named("DB_PASSWORD", DB_PASSWORD_PROPERTY) + NOT_SET);
		} else if (COMMITTED_PASSWORDS.contains(sha256(password.getBytes(StandardCharsets.UTF_8)))) {
			problems.add(named("DB_PASSWORD", DB_PASSWORD_PROPERTY) + " is the value of this repository for development");
		}
		RETIRED_KEYS.forEach((property, variable) -> {
			String keys = value(binder, property);
			for (String key : keys == null ? new String[0] : keys.split(",")) {
				// A blank entry is none, as in the application
				if (!key.isBlank()) {
					hold(holders, keyFingerprint(key.strip()), named(variable, property));
				}
			}
		});
		TEXTS.forEach((property, variable) -> {
			String text = value(binder, property);
			if (text != null) {
				// The text of a key, or the text a key was made of
				hold(holders, keyFingerprint(text.strip()), named(variable, property));
				hold(holders, sha256(text.strip().getBytes(StandardCharsets.UTF_8)), named(variable, property));
			}
		});
		// Two texts that are equal and a key share both fingerprints: one line, the longest
		List<Set<String>> shared = holders.values().stream().filter(names -> names.size() > 1).distinct().toList();
		shared.stream().filter(names -> shared.stream().noneMatch(more -> more.size() > names.size() && more.containsAll(names)))
				.forEach(names -> problems.add(String.join(" and ", names) + " hold the same value"));
		if (!problems.isEmpty()) {
			throw new IllegalStateException("The API does not start with this configuration: "
					+ String.join("; ", problems) + ".");
		}
	}

	/** An empty fingerprint is of a text that is no key. */
	private static void hold(Map<String, Set<String>> holders, String fingerprint, String name) {
		if (!fingerprint.isEmpty()) {
			holders.computeIfAbsent(fingerprint, any -> new TreeSet<>()).add(name);
		}
	}

	/** Null when it is absent, blank or a placeholder: one nothing resolved, or the {@code <...>} of a template. */
	private static String value(Binder binder, String property) {
		String value = binder.bind(property, String.class).orElse("");
		return value.isBlank() || value.contains("${") || value.strip().matches("<[^>]*>") ? null : value;
	}

	private static String keyFingerprint(Binder binder, String property) {
		String value = value(binder, property);
		return value == null ? "" : keyFingerprint(value);
	}

	/** Of the decoded bytes, so a key with or without padding is the same key; empty when the text is not base64. */
	static String keyFingerprint(String value) {
		try {
			return sha256(Base64.getDecoder().decode(value));
		} catch (IllegalArgumentException notBase64) {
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
