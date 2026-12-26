package vn.sunvibe.config.web;

import java.net.URI;
import java.net.URISyntaxException;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import vn.sunvibe.integration.WebListingPagesAdapter;

/**
 * The settings of the page signal to the web app, read and checked once at start-up (listing-detail E07-S4 spec 4.5,
 * E07S4-D5). All three empty: the signal is off. Some empty, or one malformed: the start-up stops with a message that names
 * the variable and never its value; the cause is left out where it would quote one.
 * <p>
 * Off while the public read is on is allowed, with one warning: a stored page is then renewed by its own expiry alone, so a
 * hidden listing can stay visible for longer than the 10 minutes of listing-detail BR-10 (scripts/ops/README.md section D).
 */
@Configuration(proxyBeanMethods = false)
public class ListingPageSignalConfig {

	private static final Logger log = LoggerFactory.getLogger(ListingPageSignalConfig.class);

	private static final String WEB_URL = "LISTING_PAGE_SIGNAL_WEB_URL (app.listing.page-signal.web-url)";
	private static final String KEY_ID = "LISTING_PAGE_SIGNAL_KEY_ID (app.listing.page-signal.key-id)";
	private static final String PRIVATE_KEY = "LISTING_PAGE_SIGNAL_PRIVATE_KEY (app.listing.page-signal.private-key)";

	private static final Pattern KEY_ID_FORM = Pattern.compile("^[a-z0-9-]{1,40}$");
	private static final int MAX_PORT = 65_535;

	/** This machine, or a name without a dot: a container on the network the API is on. */
	private static final Pattern HTTP_HOST = Pattern
			.compile("^(127\\.[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}|\\[::1]|[A-Za-z][A-Za-z0-9-]*)$");

	@Bean
	WebListingPagesAdapter webListingPagesAdapter(@Value("${app.listing.page-signal.web-url:}") String webUrl,
			@Value("${app.listing.page-signal.key-id:}") String keyId,
			@Value("${app.listing.page-signal.private-key:}") String privateKey,
			@Value("${app.listing.public-read.enabled:false}") boolean publicReadOn) {
		WebListingPagesAdapter pages = settingsOf(webUrl, keyId, privateKey);
		if (publicReadOn && !pages.on()) {
			log.warn("LISTING_PAGE_SIGNAL_OFF");
		}
		return pages;
	}

	/** Off when all three are blank, else bound to the web app they name; refuses anything between. */
	static WebListingPagesAdapter settingsOf(String webUrl, String keyId, String privateKey) {
		String address = trimmed(webUrl);
		String id = trimmed(keyId);
		String key = trimmed(privateKey);
		List<String> missing = new ArrayList<>();
		if (address.isEmpty()) {
			missing.add(WEB_URL);
		}
		if (id.isEmpty()) {
			missing.add(KEY_ID);
		}
		if (key.isEmpty()) {
			missing.add(PRIVATE_KEY);
		}
		if (missing.size() == 3) {
			return WebListingPagesAdapter.off();
		}
		if (!missing.isEmpty()) {
			throw new IllegalStateException("The page signal needs its three settings or none; not set: "
					+ String.join(", ", missing));
		}
		if (!KEY_ID_FORM.matcher(id).matches()) {
			throw new IllegalStateException(KEY_ID + " must be 1 to 40 lower-case letters, digits and dashes");
		}
		return WebListingPagesAdapter.to(origin(address), id, privateKey(key));
	}

	private static String trimmed(String value) {
		return value == null ? "" : value.strip();
	}

	/** The scheme, the host and the port, and nothing else, not even the slash after them. */
	private static URI origin(String address) {
		URI uri;
		try {
			uri = new URI(address);
		} catch (URISyntaxException e) {
			throw notAnOrigin();
		}
		boolean https = "https".equalsIgnoreCase(uri.getScheme());
		if (!https && !"http".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
				|| !"".equals(uri.getRawPath()) || uri.getRawQuery() != null || uri.getRawFragment() != null
				|| uri.getPort() == 0 || uri.getPort() > MAX_PORT) {
			throw notAnOrigin();
		}
		if (!https && !HTTP_HOST.matcher(uri.getHost()).matches()) {
			throw new IllegalStateException(WEB_URL
					+ " must use https, unless its host is this machine or a single name without a dot");
		}
		return uri;
	}

	private static IllegalStateException notAnOrigin() {
		return new IllegalStateException(WEB_URL + " must be an origin: http or https, a host and at most a port");
	}

	private static PrivateKey privateKey(String key) {
		try {
			return KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(key)));
		} catch (IllegalArgumentException | GeneralSecurityException e) {
			throw new IllegalStateException(PRIVATE_KEY + " must be an Ed25519 private key, PKCS#8 DER in base64");
		}
	}
}
