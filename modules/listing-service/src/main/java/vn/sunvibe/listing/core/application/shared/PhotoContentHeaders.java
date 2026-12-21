package vn.sunvibe.listing.core.application.shared;

import vn.sunvibe.listing.core.application.exception.PhotoContentTooLargeException;
import vn.sunvibe.listing.core.application.exception.PhotoRequestMalformedException;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;

import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;

/**
 * The header checks of a photo's content upload, decided before anything is read (listing-publish E06-S11 spec 4.3 rows
 * 2 to 5, in that order): {@code Content-Type: application/octet-stream} (else 415), a {@code Content-Length} (else
 * 400) of at most 20 MiB (else 413), and an RFC 9530 {@code Content-Digest} with a {@code sha-256} member (else 400).
 */
public final class PhotoContentHeaders {

    private static final String OCTET_STREAM = "application/octet-stream";
    private static final String SHA256 = "sha-256";
    private static final int SHA256_BYTES = 32;

    private PhotoContentHeaders() {
    }

    /** The declared length and the digest as lower-case hex. */
    public record ContentHeaders(long length, String sha256Hex) {

        /** The digest is not logged. */
        @Override
        public String toString() {
            return "ContentHeaders[" + length + " bytes]";
        }
    }

    /** The checked headers; a negative length is a missing or malformed one, as the container answers it. */
    public static ContentHeaders check(String contentTypeOrNull, long contentLength, String contentDigestOrNull) {
        if (!isOctetStream(contentTypeOrNull)) {
            throw new PhotoRequestMalformedException("Content-Type", true);
        }
        if (contentLength < 0) {
            throw new PhotoRequestMalformedException("Content-Length", false);
        }
        if (contentLength > ListingPhoto.MAX_SIZE_BYTES) {
            throw new PhotoContentTooLargeException();
        }
        String sha256 = sha256OrNull(contentDigestOrNull);
        if (sha256 == null) {
            throw new PhotoRequestMalformedException("Content-Digest", false);
        }
        return new ContentHeaders(contentLength, sha256);
    }

    private static boolean isOctetStream(String contentTypeOrNull) {
        if (contentTypeOrNull == null) {
            return false;
        }
        int parameters = contentTypeOrNull.indexOf(';');
        String type = (parameters < 0 ? contentTypeOrNull : contentTypeOrNull.substring(0, parameters)).trim();
        return OCTET_STREAM.equals(type.toLowerCase(Locale.ROOT));
    }

    /** The {@code sha-256} member of the dictionary as hex, or null when missing or malformed. */
    private static String sha256OrNull(String digestOrNull) {
        if (digestOrNull == null) {
            return null;
        }
        for (String member : digestOrNull.split(",")) {
            int equals = member.indexOf('=');
            if (equals < 0 || !SHA256.equals(member.substring(0, equals).trim().toLowerCase(Locale.ROOT))) {
                continue;
            }
            String value = member.substring(equals + 1).trim();
            if (value.length() < 2 || value.charAt(0) != ':' || value.charAt(value.length() - 1) != ':') {
                return null;
            }
            try {
                byte[] bytes = Base64.getDecoder().decode(value.substring(1, value.length() - 1));
                return bytes.length == SHA256_BYTES ? HexFormat.of().formatHex(bytes) : null;
            } catch (IllegalArgumentException e) {
                // not base64: malformed, as every other form that is not a digest
                return null;
            }
        }
        return null;
    }
}
