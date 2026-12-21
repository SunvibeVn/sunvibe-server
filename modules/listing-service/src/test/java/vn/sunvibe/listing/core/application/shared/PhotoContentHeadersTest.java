package vn.sunvibe.listing.core.application.shared;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.exception.PhotoContentTooLargeException;
import vn.sunvibe.listing.core.application.exception.PhotoRequestMalformedException;
import vn.sunvibe.listing.core.application.shared.PhotoContentHeaders.ContentHeaders;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The header checks of a photo's content upload (listing-publish E06-S11 spec 4.3 rows 2 to 5), in that order. */
class PhotoContentHeadersTest {

    private static final String OCTET_STREAM = "application/octet-stream";
    private static final long LIMIT = 20L * 1024 * 1024;
    private static final String DIGEST = "sha-256=:" + Base64.getEncoder().encodeToString(new byte[32]) + ":";

    @Test
    void check_validHeaders_lengthAndHexDigest() {
        ContentHeaders headers = PhotoContentHeaders.check("Application/Octet-Stream; charset=binary", LIMIT,
                "md5=:AAAA:, SHA-256=:" + Base64.getEncoder().encodeToString(new byte[32]) + ":");

        assertEquals(new ContentHeaders(LIMIT, "0".repeat(64)), headers);
        assertEquals("ContentHeaders[" + LIMIT + " bytes]", headers.toString());
    }

    @Test
    void check_mediaTypeOrLength_firstFailureAnswers() {
        for (String type : new String[] {null, "", "image/jpeg", "application/octet-stream-x"}) {
            assertMalformed("Content-Type", true, type, -1, null);
        }
        assertMalformed("Content-Length", false, OCTET_STREAM, -1, null);
        assertThrows(PhotoContentTooLargeException.class,
                () -> PhotoContentHeaders.check(OCTET_STREAM, LIMIT + 1, null));
    }

    @Test
    void check_digestMissingOrMalformed_refused() {
        for (String digest : new String[] {null, "", "md5=:AAAA:", "sha-256=AAAA", "sha-256=:AAAA:", "sha-256=:",
                "sha-256=:****:", DIGEST.substring(0, DIGEST.length() - 1)}) {
            assertMalformed("Content-Digest", false, OCTET_STREAM, LIMIT, digest);
        }
    }

    private static void assertMalformed(String field, boolean mediaType, String type, long length, String digest) {
        PhotoRequestMalformedException refused = assertThrows(PhotoRequestMalformedException.class,
                () -> PhotoContentHeaders.check(type, length, digest), type + " " + length + " " + digest);
        assertEquals(field, refused.getField());
        assertEquals(mediaType, refused.isUnsupportedMediaType());
    }
}
