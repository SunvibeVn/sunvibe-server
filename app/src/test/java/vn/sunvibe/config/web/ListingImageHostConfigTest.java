package vn.sunvibe.config.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;

import com.sun.net.httpserver.HttpServer;

import vn.sunvibe.listing.core.application.shared.external.imagehost.ImageHostPort;
import vn.sunvibe.listing.core.application.shared.external.imagehost.ImageHostUnavailableException;

/**
 * Which image host the start-up binds, and what it refuses (listing-publish E06-S14 spec 5.10, refusals 3 to 5): each refusal
 * names the property and its variable and never the value. The variables reach their settings through application.yml.
 */
class ListingImageHostConfigTest {

	private static final String PREFIX = "app.listing.public-media.";
	private static final String STORE = "LISTING_PUBLIC_MEDIA_STORE";
	private static final String BASE_URL = "LISTING_PUBLIC_MEDIA_BASE_URL";
	private static final String ZONE_ID = "LISTING_PUBLIC_MEDIA_ZONE_ID";
	private static final String PURGE_TOKEN = "LISTING_PUBLIC_MEDIA_PURGE_TOKEN";
	private static final String API_URL = PREFIX + "cloudflare.api-url";
	private static final Map<String, String> PROPERTIES = Map.of(BASE_URL, PREFIX + "base-url",
			ZONE_ID, PREFIX + "cloudflare.zone-id", PURGE_TOKEN, PREFIX + "cloudflare.purge-token");
	private static final Map<String, Object> S3 = Map.of(STORE, "s3", BASE_URL, "https://images.example.test",
			ZONE_ID, "zone-0001", PURGE_TOKEN, "test-token-0000");
	private static final List<String> KEYS = List.of("0000/400.jpg");
	private static final Duration TIME = Duration.ofSeconds(5);

	@Test
	void s3_missingZoneTokenOrBaseUrl_refused() {
		for (String missing : List.of(ZONE_ID, PURGE_TOKEN, BASE_URL)) {
			assertRefused(with(S3, missing, " "), PROPERTIES.get(missing) + " (" + missing + ")", "dev");
		}
		runner(S3).run(context -> assertNull(context.getStartupFailure()));
	}

	/** Either would otherwise end in the client's own exception, which quotes it. */
	@Test
	void s3_zoneOrTokenThatNoCallCanCarry_refused() {
		for (String value : List.of("zone 0001", "zone/0001", "zone-0001\nx: y", "zone-ă")) {
			assertRefused(with(S3, ZONE_ID, value), PROPERTIES.get(ZONE_ID) + " (" + ZONE_ID + ")", "dev");
			assertRefused(with(S3, PURGE_TOKEN, value.replace('/', ' ')), PROPERTIES.get(PURGE_TOKEN) + " (" + PURGE_TOKEN + ")",
					"dev");
		}
	}

	/** The same text as the configuration of the public store has, so the order of the beans does not matter. */
	@Test
	void baseUrl_notAnOriginOrPlainOutsideDevTestLan_refused() {
		for (String address : List.of("https://images.example.test/", "https://images.example.test/a", "https://a@images.example.test",
				"https://images.example.test?a", "https://images.example.test#a", "ftp://images.example.test",
				"images.example.test", "https://images.example.test:0", "https://images example.test")) {
			assertEquals("app.listing.public-media.base-url (LISTING_PUBLIC_MEDIA_BASE_URL) must be an origin: http or https,"
					+ " a host and at most a port", assertRefused(with(S3, BASE_URL, address), BASE_URL, "dev"));
			assertRefused(with(with(S3, STORE, "local"), BASE_URL, address), BASE_URL, "dev");
		}
		assertEquals("app.listing.public-media.base-url (LISTING_PUBLIC_MEDIA_BASE_URL) must be https outside dev, test and lan",
				assertRefused(with(S3, BASE_URL, "http://images.example.test"), BASE_URL));
	}

	/** The token goes to this address, so nothing but Cloudflare's own is taken where it is a real one. */
	@Test
	void outsideDevTestLan_anotherApiAddress_refused() {
		for (String address : List.of("https://api.example.test/client/v4", "http://api.cloudflare.com/client/v4",
				"https://api.cloudflare.com/client/v5", "https://api.cloudflare.com/client/v4/")) {
			assertRefused(with(S3, API_URL, address), API_URL);
			runner(with(S3, API_URL, address), "test").run(context -> assertNull(context.getStartupFailure(), address));
		}
		assertRefused(with(S3, API_URL, "no address"), API_URL, "dev");
	}

	@Test
	void none_notConfigured() {
		for (String store : List.of("none", " ", "NONE")) {
			runner(Map.of(STORE, store)).run(context -> {
				ImageHostPort host = context.getBean(ImageHostPort.class);
				assertThrows(ImageHostUnavailableException.class, () -> host.purge(KEYS, TIME));
				assertThrows(ImageHostUnavailableException.class, () -> host.statuses(KEYS, TIME));
			});
		}
	}

	@Test
	void local_noPurgeSettings_starts() {
		runner(Map.of(STORE, "local", BASE_URL, "http://127.0.0.1:8091"), "dev").run(context -> {
			assertNull(context.getStartupFailure());
			context.getBean(ImageHostPort.class).purge(KEYS, TIME);
		});
		assertRefused(Map.of(STORE, "local"), PROPERTIES.get(BASE_URL) + " (" + BASE_URL + ")", "dev");
	}

	/** Each of the four settings reaches the call. */
	@Test
	void s3_complete_purgesInItsZoneWithItsToken() throws IOException {
		List<String> calls = new CopyOnWriteArrayList<>();
		HttpServer cloudflare = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		cloudflare.createContext("/", exchange -> {
			calls.add(exchange.getRequestURI() + " " + exchange.getRequestHeaders().getFirst("Authorization") + " "
					+ new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			byte[] body = "{\"success\":true}".getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		cloudflare.start();
		try {
			runner(with(S3, API_URL, "http://127.0.0.1:" + cloudflare.getAddress().getPort() + "/v4"), "test")
					.run(context -> context.getBean(ImageHostPort.class).purge(KEYS, TIME));
		} finally {
			cloudflare.stop(0);
		}
		assertEquals(List.of("/v4/zones/zone-0001/purge_cache Bearer test-token-0000"
				+ " {\"files\":[\"https://images.example.test/0000/400.jpg\"]}"), calls);
	}

	// ==================== helpers ====================

	private static Map<String, Object> with(Map<String, Object> variables, String name, String value) {
		Map<String, Object> changed = new HashMap<>(variables);
		changed.put(name, value);
		return changed;
	}

	/** The start fails with a text that holds the name and none of the values, whatever wraps it. */
	private static String assertRefused(Map<String, Object> variables, String name, String... profiles) {
		String[] text = new String[1];
		runner(variables, profiles).run(context -> {
			Throwable failure = context.getStartupFailure();
			assertNotNull(failure, name);
			while (failure.getCause() != null) {
				failure = failure.getCause();
			}
			text[0] = failure.getMessage();
		});
		assertTrue(text[0].contains(name), text[0]);
		variables.forEach((variable, value) -> assertFalse(!STORE.equals(variable) && !value.toString().isBlank()
				&& text[0].contains(value.toString()), "holds the value of " + variable));
		return text[0];
	}

	/** The configuration alone, over the real application.yml and the given values, without those of this machine. */
	private static ApplicationContextRunner runner(Map<String, Object> variables, String... profiles) {
		return new ApplicationContextRunner().withUserConfiguration(ListingImageHostConfig.class).withInitializer(context -> {
			context.getEnvironment().setActiveProfiles(profiles);
			var sources = context.getEnvironment().getPropertySources();
			sources.remove("systemEnvironment");
			sources.addFirst(new MapPropertySource("variables", variables));
			try {
				new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"))
						.forEach(sources::addLast);
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		});
	}
}
