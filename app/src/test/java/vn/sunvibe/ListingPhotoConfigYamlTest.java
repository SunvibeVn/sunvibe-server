package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * The listing photo settings as shipped (listing-publish E06-S11 spec 5.6, N-1, E06S11-D9): uploads off and no store in
 * the base file, the store's keys only from the environment (ADR-002), and no committed profile that changes any of
 * them.
 */
class ListingPhotoConfigYamlTest {

	private static final String PREFIX = "app.listing.media.";

	@Test
	void baseProfile_listingMedia_uploadsOffKeysFromEnv() throws IOException {
		Map<String, String> shipped = shipped();
		List<PropertySource<?>> base = load("application.yml");

		Map<String, String> found = new LinkedHashMap<>();
		shipped.keySet().forEach(key -> found.put(key, String.valueOf(rawValue(base, PREFIX + key))));

		assertEquals(shipped, found);
	}

	@Test
	void otherProfiles_listingMedia_notSet() throws IOException {
		for (String profile : List.of("prod", "dev", "test", "lan")) {
			List<PropertySource<?>> sources = load("application-" + profile + ".yml");
			shipped().keySet().forEach(key -> assertNull(rawValue(sources, PREFIX + key),
					PREFIX + key + " must not be in the " + profile + " profile"));
		}
	}

	private static Map<String, String> shipped() {
		Map<String, String> shipped = new LinkedHashMap<>();
		shipped.put("upload-enabled", "false");
		shipped.put("store", "none");
		shipped.put("local.root", "");
		shipped.put("spool-dir", "");
		shipped.put("s3.endpoint", "");
		shipped.put("s3.quarantine-bucket", "");
		shipped.put("s3.media-bucket", "");
		shipped.put("s3.region", "auto");
		shipped.put("s3.access-key-id", "${LISTING_MEDIA_S3_ACCESS_KEY_ID:}");
		shipped.put("s3.secret-access-key", "${LISTING_MEDIA_S3_SECRET_ACCESS_KEY:}");
		shipped.put("bodies-per-instance", "16");
		return shipped;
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
}
