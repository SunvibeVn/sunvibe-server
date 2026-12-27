package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import vn.sunvibe.auth.core.infrastructure.security.ratelimit.RateLimitProperties;

/**
 * The rate-limit rules shipped in {@code application.yml} (acquisition-owner-intake spec 5.4; W9-12): the public
 * intake form allows 10 submissions per client IP per hour. The limiter itself is covered by RateLimitFilterTest.
 */
class RateLimitRulesConfigTest {

	private static final String RULES = "app.security.rate-limit.rules";

	@Test
	void baseProfile_ownerIntakeRule_isTenPerHour() throws IOException {
		List<String> rules = rules(load("application.yml"));

		assertTrue(rules.contains("POST /api/v1/public/owner-intake-requests 10 1h"), rules.toString());
	}

	@Test
	void baseProfile_ownerIntakeRule_isDeclaredOnce() throws IOException {
		long count = rules(load("application.yml")).stream()
				.filter(rule -> rule.contains("/api/v1/public/owner-intake-requests"))
				.count();

		assertEquals(1, count);
	}

	/**
	 * Auth-browser-session spec §3.1 rate-limit column and §3.8 (W10-11): each v1 path keeps the limit, window and bucket
	 * it had while its legacy pair existed. Columns: bucket, v1 path, limit, window.
	 */
	private static final List<List<String>> AUTH_RULES = List.of(
			List.of("login", "/api/v1/auth/login", "10", "1m"),
			List.of("refresh", "/api/v1/auth/session/refresh", "30", "1m"),
			List.of("registration-send-code", "/api/v1/auth/registration/phone/send-code", "5", "1h"),
			List.of("registration-verify-code", "/api/v1/auth/registration/phone/verify-code", "10", "15m"),
			List.of("registration", "/api/v1/auth/registration", "5", "1h"),
			List.of("registration-email-send-code", "/api/v1/auth/registration/email/send-code", "5", "1h"),
			List.of("registration-email-verify-code", "/api/v1/auth/registration/email/verify-code", "10", "15m"),
			List.of("registration-email", "/api/v1/auth/registration/email", "5", "1h"),
			List.of("reset-email", "/api/v1/auth/password-reset/email", "5", "1h"),
			List.of("reset-sms", "/api/v1/auth/password-reset/sms", "5", "1h"),
			List.of("reset-complete", "/api/v1/auth/password-reset/complete", "10", "15m"),
			List.of("verify-phone-send", "/api/v1/me/verification/phone/send-code", "5", "1h"),
			List.of("me-email-send", "/api/v1/me/email/send-code", "10", "1h"),
			List.of("verify-phone-confirm", "/api/v1/me/verification/phone/confirm-code", "10", "15m"),
			List.of("me-email-confirm", "/api/v1/me/email/confirm-code", "10", "15m"),
			List.of("password-change", "/api/v1/me/password/change", "10", "15m"));

	/** W10-11 */
	@Test
	void v1AuthRules_keepTheirLimitsAndBuckets() throws IOException {
		List<String> rules = rulesWithBucket(load("application.yml"));

		for (List<String> rule : AUTH_RULES) {
			String bucket = rule.get(0);
			String expected = "POST " + rule.get(1) + " " + rule.get(2) + " " + rule.get(3) + " " + bucket;
			assertTrue(rules.contains(expected), expected + " in " + rules);
			assertEquals(1, rules.stream().filter(r -> r.endsWith(" " + bucket)).count(),
					"bucket " + bucket + " is used by its v1 path only");
			assertEquals(1, rules.stream().filter(r -> r.contains(" " + rule.get(1) + " ")).count(),
					rule.get(1) + " is declared once");
		}
	}

	/** W10-60: the legacy auth paths are gone, and so are their rules. */
	@Test
	void legacyAuthPaths_haveNoRule() throws IOException {
		List<String> rules = rulesWithBucket(load("application.yml"));

		for (String prefix : List.of("/api/auth/", "/api/users/command/", "/api/user/query/")) {
			assertTrue(rules.stream().noneMatch(rule -> rule.split(" ")[1].startsWith(prefix)), prefix + " in " + rules);
		}
	}

	/** Spec §3.8, brief §6: no new limits; logout, logout-all and GET /api/v1/me stay unlimited. */
	@Test
	void logoutLogoutAllAndMe_haveNoRule() throws IOException {
		List<String> rules = rulesWithBucket(load("application.yml"));

		for (String path : List.of("/api/v1/auth/session/logout", "/api/v1/me/sessions/logout-all", "/api/v1/me")) {
			assertTrue(rules.stream().noneMatch(rule -> rule.split(" ")[1].equals(path)), path + " in " + rules);
		}
	}

	/** The rules bind to RateLimitProperties as the application binds them: the bucket is read, or null. */
	@Test
	void baseProfile_rules_bindWithTheirBuckets() throws IOException {
		RateLimitProperties properties = new Binder(ConfigurationPropertySources.from(load("application.yml")))
				.bind("app.security.rate-limit", RateLimitProperties.class)
				.orElseThrow(() -> new AssertionError("rate-limit properties not bound"));

		RateLimitProperties.Rule v1Login = properties.rules().stream()
				.filter(rule -> rule.path().equals("/api/v1/auth/login"))
				.findFirst().orElseThrow();
		assertEquals("login", v1Login.bucket());
		assertEquals(10, v1Login.limit());
		assertEquals(Duration.ofMinutes(1), v1Login.window());
		RateLimitProperties.Rule ownerIntake = properties.rules().stream()
				.filter(rule -> rule.path().equals("/api/v1/public/owner-intake-requests"))
				.findFirst().orElseThrow();
		assertNull(ownerIntake.bucket());
		assertEquals(rulesWithBucket(load("application.yml")).size(), properties.rules().size());
	}

	/** E05-S5 spec S5-D4, OC-3: the owner's agreement commands take 10 per 15 minutes per address, in their own bucket. */
	@Test
	void meBrokerageAgreementRule_postTenPerFifteenMinutes() throws IOException {
		List<String> rules = rulesWithBucket(load("application.yml"));

		assertTrue(rules.contains("POST /api/v1/me/brokerage-agreements/** 10 15m me-brokerage-agreement"),
				rules.toString());
		assertEquals(1, rules.stream().filter(rule -> rule.endsWith(" me-brokerage-agreement")).count(),
				"bucket me-brokerage-agreement is used by its one path only");
		assertTrue(rules.stream().noneMatch(rule -> rule.split(" ")[1].equals("/api/v1/me/brokerage-agreements")),
				"the owner's read stays unlimited");

		RateLimitProperties properties = new Binder(ConfigurationPropertySources.from(load("application.yml")))
				.bind("app.security.rate-limit", RateLimitProperties.class)
				.orElseThrow(() -> new AssertionError("rate-limit properties not bound"));
		RateLimitProperties.Rule rule = properties.rules().stream()
				.filter(each -> each.path().equals("/api/v1/me/brokerage-agreements/**"))
				.findFirst().orElseThrow();
		assertEquals("me-brokerage-agreement", rule.bucket());
		assertEquals(10, rule.limit());
		assertEquals(Duration.ofMinutes(15), rule.window());
	}

	/**
	 * listing-publish E06-S7 spec E06S7-D8, PB-14: the anonymous public listing read takes 60 GETs a minute per address,
	 * in its own bucket, declared once. The sitemap feed takes 10 in its own bucket (listing-detail E07-S4 spec E07S4-D9);
	 * its rule stands before the detail's, whose pattern matches the feed's path too, and the first match counts.
	 */
	@Test
	void publicListingReadRule_getSixtyPerMinute() throws IOException {
		List<String> rules = rulesWithBucket(load("application.yml"));

		assertEquals(List.of("GET /api/v1/public/listings 60 1m public-listing-list",
						"GET /api/v1/public/listings/sitemap-entries 10 1m public-listing-sitemap",
						"GET /api/v1/public/listings/* 60 1m public-listing-read"),
				rules.stream().filter(rule -> rule.contains("/api/v1/public/listings")).toList());
		assertEquals(1, rules.stream().filter(rule -> rule.endsWith(" public-listing-read")).count(),
				"bucket public-listing-read is used by its one path only");
	}

	/**
	 * listing-search E07-S13 spec E07S13-D14, listing-detail E07-S4 spec E07S4-D9: the three public listing reads have a key
	 * limit, 1,200 a minute for the list and the detail and 240 for the sitemap feed; every other rule has none, and the
	 * list's bucket is used by its one path only.
	 */
	@Test
	void publicListingListRule_keyLimitOnItsRuleOnly() throws IOException {
		RateLimitProperties properties = new Binder(ConfigurationPropertySources.from(load("application.yml")))
				.bind("app.security.rate-limit", RateLimitProperties.class)
				.orElseThrow(() -> new AssertionError("rate-limit properties not bound"));

		List<String> keyed = properties.rules().stream()
				.filter(rule -> rule.keyLimit() != null)
				.map(rule -> rule.method() + " " + rule.path() + " " + rule.keyLimit())
				.toList();
		assertEquals(List.of("GET /api/v1/public/listings 1200", "GET /api/v1/public/listings/sitemap-entries 240",
				"GET /api/v1/public/listings/* 1200"), keyed);
		assertEquals(1, rulesWithBucket(load("application.yml")).stream()
				.filter(rule -> rule.endsWith(" public-listing-list")).count(),
				"bucket public-listing-list is used by its one path only");
	}

	/**
	 * listing-detail E07-S2 spec E07S2-D5: the anonymous report takes 5 POSTs an hour per address, declared once, in its
	 * own bucket that serves no other path, and without a key limit, so the service key never lifts it.
	 */
	@Test
	void publicListingReportRule_postFivePerHourOwnBucket() throws IOException {
		List<String> rules = rulesWithBucket(load("application.yml"));

		assertEquals(List.of("POST /api/v1/public/listing-reports 5 1h public-listing-report"),
				rules.stream().filter(rule -> rule.contains("/api/v1/public/listing-reports")).toList());
		assertEquals(1, rules.stream().filter(rule -> rule.endsWith(" public-listing-report")).count(),
				"bucket public-listing-report is used by its one path only");
		RateLimitProperties properties = new Binder(ConfigurationPropertySources.from(load("application.yml")))
				.bind("app.security.rate-limit", RateLimitProperties.class)
				.orElseThrow(() -> new AssertionError("rate-limit properties not bound"));
		RateLimitProperties.Rule rule = properties.rules().stream()
				.filter(each -> each.path().equals("/api/v1/public/listing-reports"))
				.findFirst().orElseThrow();
		assertNull(rule.keyLimit());
	}

	/** The staff list of duplicate cases takes 60 GETs a minute per address, in its own bucket; no other path of a case has a rule. */
	@Test
	void staffCaseListRule_getSixtyPerMinuteOwnBucket() throws IOException {
		List<String> rules = rulesWithBucket(load("application.yml"));

		assertEquals(List.of("GET /api/v1/staff/inventory-cases 60 1m staff-case-list"),
				rules.stream().filter(rule -> rule.contains("/api/v1/staff/inventory-cases")).toList());
		assertEquals(1, rules.stream().filter(rule -> rule.endsWith(" staff-case-list")).count(),
				"bucket staff-case-list is used by its one path only");
	}

	/** E07S13-D12: the service keys come from their variables only, empty by default (no key). */
	@Test
	void serviceKeys_fromTheirVariablesOnly() throws IOException {
		List<PropertySource<?>> sources = load("application.yml");

		assertEquals("${LISTING_READ_SERVICE_KEY:}", value(sources, "app.security.rate-limit.service-keys.current"));
		assertEquals("${LISTING_READ_SERVICE_KEY_NEXT:}", value(sources, "app.security.rate-limit.service-keys.next"));
	}

	/** Each rule as "METHOD path limit window bucket", in file order; the bucket is "null" when absent. */
	private static List<String> rulesWithBucket(List<PropertySource<?>> sources) {
		List<String> rules = rules(sources);
		List<String> withBucket = new ArrayList<>();
		for (int i = 0; i < rules.size(); i++) {
			withBucket.add(rules.get(i) + " " + value(sources, RULES + "[" + i + "].bucket"));
		}
		return withBucket;
	}

	/** Each rule as "METHOD path limit window", in file order. */
	private static List<String> rules(List<PropertySource<?>> sources) {
		List<String> rules = new ArrayList<>();
		for (int i = 0; value(sources, RULES + "[" + i + "].path") != null; i++) {
			String prefix = RULES + "[" + i + "].";
			rules.add(value(sources, prefix + "method") + " " + value(sources, prefix + "path") + " "
					+ value(sources, prefix + "limit") + " " + value(sources, prefix + "window"));
		}
		return rules;
	}

	private static List<PropertySource<?>> load(String name) throws IOException {
		return new YamlPropertySourceLoader().load(name, new ClassPathResource(name));
	}

	private static String value(List<PropertySource<?>> sources, String key) {
		return sources.stream()
				.map(source -> source.getProperty(key))
				.filter(Objects::nonNull)
				.map(String::valueOf)
				.findFirst()
				.orElse(null);
	}
}
