package vn.sunvibe.listing.core.application.command;

import java.io.InputStream;

/**
 * The request body of a content upload, unread, with the headers that announce it as sent (listing-publish E06-S11 spec
 * 4.3).
 *
 * @param contentLength negative when the request named none or not a number
 */
public record PhotoBodyInput(InputStream stream, String contentTypeOrNull, long contentLength,
                             String contentDigestOrNull) {

    /** No header value is printed. */
    @Override
    public String toString() {
        return "PhotoBodyInput[" + contentLength + " bytes]";
    }
}
