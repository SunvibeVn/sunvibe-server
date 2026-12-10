package vn.sunvibe.listing.core.infrastructure.security;

import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The report's keyed hashes (listing-detail E07-S2 spec E07S2-D4): HMAC-SHA256 in 64 lower-case hex characters, over
 * inputs prefixed per kind so they differ from any other module's hash under the same key, of the raw address with no
 * normalisation, and a key checked at start-up without ever quoting it.
 */
class HmacListingReportHasherTest {

    private static final byte[] KEY_BYTES = sequence(32);
    private static final String BASE64_KEY = Base64.getEncoder().encodeToString(KEY_BYTES);

    @Test
    void hashAddress_anyAddress_sixtyFourLowerHex() {
        HmacListingReportHasher hasher = new HmacListingReportHasher(BASE64_KEY);

        String hash = hasher.hashAddress("127.0.0.1");

        assertTrue(hash.matches("^[0-9a-f]{64}$"));
        assertEquals(hash, hasher.hashAddress("127.0.0.1"));
    }

    @Test
    void hashAddress_prefix_differsFromBareHmac() throws Exception {
        String hash = new HmacListingReportHasher(BASE64_KEY).hashAddress("127.0.0.1");

        assertNotEquals(hmac("127.0.0.1"), hash);
        assertEquals(hmac("listing-report:ip:127.0.0.1"), hash);
    }

    @Test
    void hashUserAgent_prefix_differsFromAddressHash() throws Exception {
        HmacListingReportHasher hasher = new HmacListingReportHasher(BASE64_KEY);

        assertNotEquals(hasher.hashAddress("x"), hasher.hashUserAgent("x"));
        assertEquals(hmac("listing-report:ua:x"), hasher.hashUserAgent("x"));
    }

    @Test
    void hashUserAgent_null_null() {
        assertNull(new HmacListingReportHasher(BASE64_KEY).hashUserAgent(null));
    }

    @Test
    void constructor_keyUnderThirtyTwoBytesOrNotBase64_refused() {
        String shortKey = Base64.getEncoder().encodeToString(sequence(31));

        for (String bad : new String[] {shortKey, "not base64!", null}) {
            IllegalStateException refused = assertThrows(IllegalStateException.class,
                    () -> new HmacListingReportHasher(bad));

            assertEquals("app.listing.report.hash-key must be base64 of at least 32 bytes", refused.getMessage());
            assertNull(refused.getCause());
            if (bad != null) {
                assertFalse(refused.getMessage().contains(bad));
            }
        }
    }

    @Test
    void hashAddress_twoAddressesOfOneIpv6Prefix_twoHashes() {
        HmacListingReportHasher hasher = new HmacListingReportHasher(BASE64_KEY);

        assertNotEquals(hasher.hashAddress("2001:db8:1:2::1"), hasher.hashAddress("2001:db8:1:2::2"));
    }

    private static String hmac(String input) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY_BYTES, "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
    }

    /** The bytes 0x01, 0x02 ... up to {@code length}. */
    private static byte[] sequence(int length) {
        byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) {
            bytes[i] = (byte) (i + 1);
        }
        return bytes;
    }
}
