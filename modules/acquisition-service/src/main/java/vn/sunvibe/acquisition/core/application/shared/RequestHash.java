package vn.sunvibe.acquisition.core.application.shared;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * SHA-256 in hex of the values of a request, to tell whether a reused idempotency key still names the same request.
 * Stored hashes are compared with new ones for 24 hours, across a deploy too, so the format must not change.
 */
public final class RequestHash {

    private RequestHash() {
    }

    /** Each value goes in with its length, so text moved over the border of two values changes the hash. */
    public static String of(Object... values) {
        StringBuilder canonical = new StringBuilder();
        for (Object value : values) {
            if (value == null) {
                canonical.append("-|");
            } else {
                String text = value.toString();
                canonical.append(text.length()).append(':').append(text).append('|');
            }
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available.", e);
        }
    }
}
