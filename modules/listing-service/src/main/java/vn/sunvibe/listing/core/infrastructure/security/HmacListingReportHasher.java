package vn.sunvibe.listing.core.infrastructure.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.shared.external.security.ListingReportHashPort;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HexFormat;

/**
 * HMAC-SHA256 implementation of {@link ListingReportHashPort} (listing-detail E07-S2 spec E07S2-D4), built like
 * acquisition's {@code HmacConsentHasher}. Each input is prefixed with its kind, so a report's hashes cannot be linked to
 * another module's even under the same key; the raw address is hashed as the server saw it, with no normalisation. The
 * key comes from {@code app.listing.report.hash-key} (by default the acquisition key); a key that is not base64 of at
 * least 32 bytes stops the start-up. No message of this class ever contains the key or a hashed value.
 */
@Component
public class HmacListingReportHasher implements ListingReportHashPort {

    private static final String ALGORITHM = "HmacSHA256";
    private static final int MIN_KEY_BYTES = 32;
    private static final String ADDRESS_PREFIX = "listing-report:ip:";
    private static final String USER_AGENT_PREFIX = "listing-report:ua:";
    private static final String BAD_KEY = "app.listing.report.hash-key must be base64 of at least 32 bytes";

    private final byte[] key;

    public HmacListingReportHasher(@Value("${app.listing.report.hash-key}") String base64Key) {
        this.key = decode(base64Key);
    }

    @Override
    public String hashAddress(String address) {
        return hmac(ADDRESS_PREFIX + address);
    }

    @Override
    public String hashUserAgent(String userAgentOrNull) {
        return userAgentOrNull == null ? null : hmac(USER_AGENT_PREFIX + userAgentOrNull);
    }

    private String hmac(String input) {
        try {
            // Mac is not thread-safe, so each call builds its own
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            return HexFormat.of().formatHex(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable.", e);
        }
    }

    private static byte[] decode(String base64Key) {
        if (base64Key == null) {
            throw new IllegalStateException(BAD_KEY);
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(base64Key);
        } catch (IllegalArgumentException e) {
            // The decoder message can quote part of the key, so it is not chained
            throw new IllegalStateException(BAD_KEY);
        }
        if (decoded.length < MIN_KEY_BYTES) {
            throw new IllegalStateException(BAD_KEY);
        }
        return decoded;
    }
}
