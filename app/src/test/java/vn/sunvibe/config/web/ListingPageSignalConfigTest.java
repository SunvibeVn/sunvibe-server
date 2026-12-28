package vn.sunvibe.config.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.Key;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import vn.sunvibe.integration.WebListingPagesAdapter;

/**
 * The settings of the page signal, read and checked at start-up (listing-detail E07-S4 spec 4.5, E07S4-D5): all empty is
 * off, everything else is complete and well-formed or stops the start-up with the variable's name and never its value; off
 * beside an open public read is one warning. The keys are made here.
 */
class ListingPageSignalConfigTest {

	private static final String WEB_URL = "LISTING_PAGE_SIGNAL_WEB_URL";
	private static final String KEY_ID = "LISTING_PAGE_SIGNAL_KEY_ID";
	private static final String PRIVATE_KEY = "LISTING_PAGE_SIGNAL_PRIVATE_KEY";
	private static final String ORIGIN = "https://www.example.test";
	private static final String ID = "page-0001";

	private final KeyPair pair = pair("Ed25519");
	private final ListAppender<ILoggingEvent> log = new ListAppender<>();

	@BeforeEach
	void watchTheLog() {
		log.start();
		configLogger().addAppender(log);
	}

	@AfterEach
	void leaveTheLog() {
		configLogger().detachAppender(log);
	}

	// ==================== the settings ====================

	@Test
	void settings_allEmpty_off() {
		assertFalse(ListingPageSignalConfig.settingsOf("", "", "").on());
		assertFalse(ListingPageSignalConfig.settingsOf(" ", "\t", "\n").on());
		assertFalse(ListingPageSignalConfig.settingsOf(null, null, null).on());
	}

	@Test
	void settings_complete_on() {
		assertTrue(ListingPageSignalConfig.settingsOf(ORIGIN, ID, text(pair.getPrivate())).on());
		assertTrue(ListingPageSignalConfig.settingsOf(" " + ORIGIN + "\n", " " + ID, text(pair.getPrivate()) + "\n").on(),
				"white space around a value is not part of it");
	}

	@Test
	void settings_someMissing_refusedNamingTheVariable() {
		String[] full = { ORIGIN, ID, text(pair.getPrivate()) };
		String[] names = { WEB_URL, KEY_ID, PRIVATE_KEY };
		for (int set = 1; set < 7; set++) {
			String[] some = new String[3];
			List<String> missing = new ArrayList<>();
			List<String> present = new ArrayList<>();
			for (int index = 0; index < 3; index++) {
				boolean given = (set & 1 << index) != 0;
				some[index] = given ? full[index] : "";
				(given ? present : missing).add(names[index]);
			}
			String message = refusal(some[0], some[1], some[2]);

			for (String name : missing) {
				assertTrue(message.contains(name + " ("), "names " + name);
			}
			for (String name : present) {
				assertFalse(message.contains(name), "does not name " + name);
			}
		}
	}

	@Test
	void settings_keyNotEd25519Pkcs8_refusedWithoutTheValue() {
		for (String key : List.of("no key at all", "dGVzdA==", text(pair("Ed448").getPrivate()), text(pair("EC").getPrivate()),
				text(pair("X25519").getPrivate()), text(pair.getPublic()))) {
			assertTrue(refusal(ORIGIN, ID, key).contains(PRIVATE_KEY + " ("), "names the variable");
		}
	}

	@Test
	void settings_keyIdMalformed_refused() {
		for (String id : List.of("Page-0001", "page_0001", "page 0001", "trang-số-1", "p".repeat(41), "page-0001\nx: y")) {
			assertTrue(refusal(ORIGIN, id, text(pair.getPrivate())).contains(KEY_ID + " ("), "names the variable");
		}
		assertTrue(ListingPageSignalConfig.settingsOf(ORIGIN, "p".repeat(40), text(pair.getPrivate())).on());
	}

	@Test
	void settings_addressNotAnOrigin_refused() {
		for (String address : List.of(ORIGIN + "/", ORIGIN + "/vi", "https://user@www.example.test",
				"https://user:word@www.example.test", ORIGIN + "?a=b", ORIGIN + "?", ORIGIN + "#top", ORIGIN + "#",
				"ftp://www.example.test", "www.example.test", "//www.example.test", "https://", "https:///vi", "https:web",
				"https://www.example.test:0", "https://www.example.test:65536", "https://www example.test")) {
			assertTrue(refusal(address, ID, text(pair.getPrivate())).contains(WEB_URL + " ("), address);
		}
	}

	@Test
	void settings_httpToAPublicName_refused() {
		for (String address : List.of("http://www.example.test", "http://www.example.test:3000", "http://203.0.113.7",
				"http://127.0.0.1.example.test", "http://localhost.example.test", "http://[2001:db8::1]:3000")) {
			assertTrue(refusal(address, ID, text(pair.getPrivate())).contains(WEB_URL + " ("), address);
		}
	}

	@Test
	void settings_httpToLoopbackOrSingleLabelHost_accepted() {
		for (String address : List.of("http://localhost:3000", "http://127.0.0.1:3000", "http://127.8.9.10", "http://[::1]:3000",
				"http://web:3000", "http://sunvibe-ui", ORIGIN, "https://www.example.test:8443", "https://web")) {
			assertTrue(ListingPageSignalConfig.settingsOf(address, ID, text(pair.getPrivate())).on(), address);
		}
	}

	// ==================== the start ====================

	@Test
	void startUp_offWithPublicReadOn_warnsOnce() {
		runner(Map.of("LISTING_PUBLIC_READ_ENABLED", "true")).run(context -> {
			assertFalse(context.getBean(WebListingPagesAdapter.class).on());
			assertEquals(List.of("WARN LISTING_PAGE_SIGNAL_OFF"), lines());
		});
	}

	@Test
	void startUp_offWithPublicReadOff_silent() {
		runner(Map.of()).run(context -> {
			assertFalse(context.getBean(WebListingPagesAdapter.class).on());
			assertEquals(List.of(), lines());
		});
	}

	/** Each variable reaches its setting through application.yml; on is no reason for a line. */
	@Test
	void startUp_threeVariables_onAndSilent() {
		runner(Map.of(WEB_URL, ORIGIN, KEY_ID, ID, PRIVATE_KEY, text(pair.getPrivate()), "LISTING_PUBLIC_READ_ENABLED", "true"))
				.run(context -> {
					assertTrue(context.getBean(WebListingPagesAdapter.class).on());
					assertEquals(List.of(), lines());
				});
		for (String missing : List.of(WEB_URL, KEY_ID, PRIVATE_KEY)) {
			Map<String, Object> variables = new java.util.HashMap<>(Map.of(WEB_URL, ORIGIN, KEY_ID, ID, PRIVATE_KEY,
					text(pair.getPrivate())));
			variables.remove(missing);
			runner(variables).run(context -> {
				assertNotNull(context.getStartupFailure(), missing);
				Throwable root = context.getStartupFailure();
				while (root.getCause() != null) {
					root = root.getCause();
				}
				assertTrue(root.getMessage().contains(missing + " ("), missing);
			});
		}
	}

	// ==================== helpers ====================

	/** The refusal's text, which holds none of the three values, and no cause that could quote one. */
	private static String refusal(String webUrl, String keyId, String privateKey) {
		IllegalStateException refused = assertThrows(IllegalStateException.class,
				() -> ListingPageSignalConfig.settingsOf(webUrl, keyId, privateKey));
		assertNull(refused.getCause());
		for (String value : List.of(webUrl, keyId, privateKey)) {
			assertFalse(!value.isEmpty() && refused.getMessage().contains(value), "holds a value");
		}
		return refused.getMessage();
	}

	/** The configuration alone, over the real application.yml and the given variables, without those of this machine. */
	private static ApplicationContextRunner runner(Map<String, Object> variables) {
		return new ApplicationContextRunner().withUserConfiguration(ListingPageSignalConfig.class)
				.withInitializer(context -> {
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

	private List<String> lines() {
		return log.list.stream().map(event -> event.getLevel() + " " + event.getFormattedMessage()).toList();
	}

	private static Logger configLogger() {
		return (Logger) LoggerFactory.getLogger(ListingPageSignalConfig.class);
	}

	private static KeyPair pair(String algorithm) {
		try {
			return KeyPairGenerator.getInstance(algorithm).generateKeyPair();
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	private static String text(Key key) {
		return Base64.getEncoder().encodeToString(key.getEncoded());
	}
}
