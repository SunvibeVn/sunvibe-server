package vn.sunvibe.config.web;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import vn.sunvibe.integration.CloudflareImageHostAdapter;

/**
 * The settings of the image domain in front of the public photos, read and checked once at start-up (listing-publish E06-S14
 * spec 5.10, refusals 3 to 5; E06S14-P5). A message names the property and its variable and never the value.
 * <p>
 * The listing module checks the public store's own settings; the base URL is checked by both, with one text, because either
 * may be made first.
 */
@Configuration(proxyBeanMethods = false)
public class ListingImageHostConfig {

	private static final String PREFIX = "app.listing.public-media.";
	private static final String STORE = PREFIX + "store";
	private static final String STORE_NAME = STORE + " (LISTING_PUBLIC_MEDIA_STORE)";
	private static final String BASE_URL = PREFIX + "base-url";
	private static final String BASE_URL_NAME = BASE_URL + " (LISTING_PUBLIC_MEDIA_BASE_URL)";
	private static final String ZONE_ID = PREFIX + "cloudflare.zone-id";
	private static final String ZONE_ID_NAME = ZONE_ID + " (LISTING_PUBLIC_MEDIA_ZONE_ID)";
	private static final String PURGE_TOKEN = PREFIX + "cloudflare.purge-token";
	private static final String PURGE_TOKEN_NAME = PURGE_TOKEN + " (LISTING_PUBLIC_MEDIA_PURGE_TOKEN)";
	private static final String API_URL = PREFIX + "cloudflare.api-url";
	private static final String CLOUDFLARE = "https://api.cloudflare.com/client/v4";

	private static final Set<String> NON_PRODUCTION_PROFILES = Set.of("dev", "test", "lan");
	private static final Pattern ZONE_ID_FORM = Pattern.compile("[A-Za-z0-9_-]+");
	/** What a header can carry; the client would refuse another one with a message that quotes it. */
	private static final Pattern TOKEN_FORM = Pattern.compile("[!-~]+");
	private static final int MAX_PORT = 65_535;

	/** An unknown store is refused by the listing module's configuration. */
	@Bean
	CloudflareImageHostAdapter imageHost(Environment environment) {
		boolean nonProduction = isNonProduction(environment.getActiveProfiles());
		return switch (text(environment, STORE).toLowerCase(Locale.ROOT)) {
			case "local" -> CloudflareImageHostAdapter.local(baseUrl(environment, nonProduction));
			case "s3" -> CloudflareImageHostAdapter.cloudflare(baseUrl(environment, nonProduction),
					apiUrl(environment, nonProduction), required(environment, ZONE_ID, ZONE_ID_NAME, ZONE_ID_FORM),
					required(environment, PURGE_TOKEN, PURGE_TOKEN_NAME, TOKEN_FORM));
			default -> CloudflareImageHostAdapter.notConfigured();
		};
	}

	/** The scheme, the host and at most a port, and nothing else, not even the slash after them. */
	private static URI baseUrl(Environment environment, boolean nonProduction) {
		String address = text(environment, BASE_URL);
		if (address.isEmpty()) {
			throw missing(BASE_URL_NAME);
		}
		URI uri = addressOrNull(address);
		if (uri == null || uri.getRawUserInfo() != null || !"".equals(uri.getRawPath()) || uri.getRawQuery() != null
				|| uri.getRawFragment() != null || uri.getPort() == 0 || uri.getPort() > MAX_PORT) {
			throw new IllegalStateException(BASE_URL_NAME
					+ " must be an origin: http or https, a host and at most a port");
		}
		if (!nonProduction && !"https".equalsIgnoreCase(uri.getScheme())) {
			throw new IllegalStateException(BASE_URL_NAME + " must be https outside dev, test and lan");
		}
		return uri;
	}

	/** The purge token goes there: another address than Cloudflare's own is for a test on this machine. */
	private static URI apiUrl(Environment environment, boolean nonProduction) {
		String address = text(environment, API_URL);
		if (!nonProduction && !CLOUDFLARE.equals(address)) {
			throw new IllegalStateException(API_URL + " may be another address than Cloudflare's own only in dev, test and lan");
		}
		URI uri = addressOrNull(address);
		if (uri == null) {
			throw new IllegalStateException(API_URL + " must be an http or https address");
		}
		return uri;
	}

	private static String required(Environment environment, String property, String name, Pattern form) {
		String value = text(environment, property);
		if (value.isEmpty()) {
			throw missing(name);
		}
		if (!form.matcher(value).matches()) {
			throw new IllegalStateException(name + " holds a character that it cannot have");
		}
		return value;
	}

	private static IllegalStateException missing(String name) {
		return new IllegalStateException(name + " is required with a store in " + STORE_NAME);
	}

	private static URI addressOrNull(String address) {
		try {
			URI uri = new URI(address);
			boolean web = "https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme());
			return web && uri.getHost() != null ? uri : null;
		} catch (URISyntaxException e) {
			return null;
		}
	}

	private static boolean isNonProduction(String[] profiles) {
		return profiles.length > 0 && Arrays.stream(profiles).allMatch(NON_PRODUCTION_PROFILES::contains);
	}

	private static String text(Environment environment, String property) {
		return environment.getProperty(property, "").strip();
	}
}
