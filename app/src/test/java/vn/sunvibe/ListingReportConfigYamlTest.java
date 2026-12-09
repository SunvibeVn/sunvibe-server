package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Objects;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.ClassPathResource;

/**
 * The two settings of the anonymous report as shipped (listing-detail E07-S2 spec E07S2-D2, D4): the hash key falls back
 * to the acquisition key, so no new secret is needed and the base profile still cannot start without one; the company's
 * channel is empty unless the environment sets it. Built from the yml only, with no system environment, so a variable
 * set on the machine running the tests changes nothing; as {@link ConfigSecretsGuardTest}, no assertion prints a key.
 */
class ListingReportConfigYamlTest {

	private static final String HASH_KEY = "app.listing.report.hash-key";
	private static final String CHANNEL = "app.listing.company-channel.value";

	@Test
	void baseProfile_reportKeysPlaceholders_raw() throws IOException {
		List<PropertySource<?>> base = load("application.yml");

		assertEquals(List.of("${LISTING_REPORT_HASH_KEY:${app.acquisition.hash-key}}", "${LISTING_COMPANY_CHANNEL:}"),
				List.of(String.valueOf(rawValue(base, HASH_KEY)), String.valueOf(rawValue(base, CHANNEL))));
	}

	/** Strict resolution, as {@code @Value} does: without the variables the key falls to the acquisition key's. */
	@Test
	void baseProfile_noVariables_hashKeyUnresolved() throws IOException {
		PropertySourcesPropertyResolver resolver = resolver(load("application.yml"));

		assertThrows(IllegalArgumentException.class, () -> resolver.getProperty(HASH_KEY),
				HASH_KEY + " must not resolve without a key variable");
		assertEquals("", resolver.getProperty(CHANNEL));
	}

	@Test
	void testAndDevProfiles_hashKey_base64OfThirtyTwoBytesOrMore() throws IOException {
		for (String profile : List.of("test", "dev")) {
			PropertySourcesPropertyResolver resolver = resolver(load("application-" + profile + ".yml"),
					load("application.yml"));
			String key = resolver.getProperty(HASH_KEY);
			if (key == null) {
				fail(HASH_KEY + " must resolve in the " + profile + " profile");
			}
			byte[] bytes;
			try {
				bytes = Base64.getDecoder().decode(key);
			} catch (IllegalArgumentException e) {
				// The decoder message would quote part of the key
				bytes = fail(HASH_KEY + " must be base64 in the " + profile + " profile");
			}
			assertTrue(bytes.length >= 32, HASH_KEY + " must be at least 256 bits in the " + profile + " profile");
		}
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
