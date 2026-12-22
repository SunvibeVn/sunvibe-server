package vn.sunvibe.shared.web;

import java.util.regex.Pattern;

/**
 * The raw photo content endpoints: survey's upload and variant read (survey-media spec A-13) and the same two of listing
 * photos (listing-publish E06-S11 spec 4.3, E06-S13 spec 4.2). Their 401, 403 and 404 answers carry
 * {@code Connection: close}, since the body was not read, and no EntityManager stays open while their bytes move. In
 * shared-service so the app's security and web configuration use it without depending on a feature module.
 */
public final class MediaContentPaths {

    /** {@code PUT /api/v1/staff/survey-media/{mediaId}/content}. */
    public static final String UPLOAD_PATTERN = "/api/v1/staff/survey-media/*/content";
    /** {@code GET /api/v1/staff/survey-media/{mediaId}/content/{variant}}. */
    public static final String READ_PATTERN = "/api/v1/staff/survey-media/*/content/*";

    private static final Pattern CONTENT_PATH = Pattern.compile("^/api/v1/staff/survey-media/[^/]+/content(/[^/]+)?/?$");
    /**
     * {@code PUT /api/v1/staff/listings/{listingId}/photos/{photoId}/content} and
     * {@code GET /api/v1/staff/listings/{listingId}/photos/{photoId}/content/{variant}}.
     */
    private static final Pattern LISTING_CONTENT_PATH =
            Pattern.compile("^/api/v1/staff/listings/[^/]+/photos/[^/]+/content(/[^/]+)?/?$");

    private MediaContentPaths() {
    }

    /** True for a request URI of one of the four content endpoints. */
    public static boolean isContentPath(String requestUri) {
        return requestUri != null && (CONTENT_PATH.matcher(requestUri).matches()
                || LISTING_CONTENT_PATH.matcher(requestUri).matches());
    }
}
