package vn.sunvibe;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * The settings of the public photo store as shipped (listing-publish E06-S14 spec 5.10), the twin of
 * {@link ListingPhotoConfigYamlTest}: publication off and no store unless a variable says so, each value an operator sets
 * read from its variable, and no committed profile that changes any of them.
 */
class ListingPublicPhotoConfigYamlTest {

	private static final String PREFIX = "app.listing.public-media.";

	@Test
	void baseProfile_publicMedia_offEmptyFromEnv() throws IOException {
		assertEquals(shipped(), block("application.yml"));
	}

	/** The one thing a profile sets: no test meets a turn of a loop that it did not start. */
	@Test
	void otherProfiles_publicMedia_onlyTheTestDelays() throws IOException {
		assertEquals(Map.of("worker.poll", "24h", "sweep.start-delay", "24h"), block("application-test.yml"));
		for (String profile : List.of("prod", "dev", "lan")) {
			assertEquals(Map.of(), block("application-" + profile + ".yml"), "the " + profile + " profile");
		}
	}

	private static Map<String, String> shipped() {
		Map<String, String> shipped = new TreeMap<>();
		shipped.put("publication-enabled", "${LISTING_PUBLIC_MEDIA_PUBLICATION_ENABLED:false}");
		shipped.put("store", "${LISTING_PUBLIC_MEDIA_STORE:none}");
		shipped.put("local.root", "${LISTING_PUBLIC_MEDIA_LOCAL_ROOT:}");
		shipped.put("s3.endpoint", "${LISTING_PUBLIC_MEDIA_S3_ENDPOINT:}");
		shipped.put("s3.bucket", "${LISTING_PUBLIC_MEDIA_S3_BUCKET:}");
		shipped.put("s3.region", "auto");
		shipped.put("s3.access-key-id", "${LISTING_PUBLIC_MEDIA_S3_ACCESS_KEY_ID:}");
		shipped.put("s3.secret-access-key", "${LISTING_PUBLIC_MEDIA_S3_SECRET_ACCESS_KEY:}");
		shipped.put("base-url", "${LISTING_PUBLIC_MEDIA_BASE_URL:}");
		shipped.put("cloudflare.zone-id", "${LISTING_PUBLIC_MEDIA_ZONE_ID:}");
		shipped.put("cloudflare.purge-token", "${LISTING_PUBLIC_MEDIA_PURGE_TOKEN:}");
		shipped.put("cloudflare.api-url", "https://api.cloudflare.com/client/v4");
		shipped.put("worker.poll", "5s");
		shipped.put("sweep.start-delay", "2m");
		shipped.put("sweep.interval", "1h");
		return shipped;
	}

	/** Every property of the block in the file, as it is written there. */
	private static Map<String, String> block(String file) throws IOException {
		Map<String, String> found = new LinkedHashMap<>();
		for (PropertySource<?> source : new YamlPropertySourceLoader().load(file, new ClassPathResource(file))) {
			for (String name : ((EnumerablePropertySource<?>) source).getPropertyNames()) {
				if (name.startsWith(PREFIX)) {
					found.put(name.substring(PREFIX.length()), Objects.toString(source.getProperty(name)));
				}
			}
		}
		return new TreeMap<>(found);
	}
}
