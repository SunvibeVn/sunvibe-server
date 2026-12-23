package vn.sunvibe.shared.web;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which request URIs are raw photo content endpoints, whose refusals close the connection (survey-media spec A-13;
 * listing-publish E06-S11 spec 4.3, 5.11, E06-S13 spec 4.2).
 */
class MediaContentPathsTest {

    private static final String PHOTO = "/api/v1/staff/listings/01JLISTING0000000000000001/photos/01JPHOTO1";

    @Test
    void isContentPath_surveyUploadAndRead_true() {
        for (String path : List.of("/api/v1/staff/survey-media/01M/content", "/api/v1/staff/survey-media/01M/content/",
                "/api/v1/staff/survey-media/01M/content/thumb", "/api/v1/staff/survey-media/01M/content/thumb/")) {
            assertTrue(MediaContentPaths.isContentPath(path), path);
        }
        assertEquals("/api/v1/staff/survey-media/*/content", MediaContentPaths.UPLOAD_PATTERN);
        assertEquals("/api/v1/staff/survey-media/*/content/*", MediaContentPaths.READ_PATTERN);
    }

    @Test
    void isContentPath_listingContentPut_true() {
        assertTrue(MediaContentPaths.isContentPath(PHOTO + "/content"));
        assertTrue(MediaContentPaths.isContentPath(PHOTO + "/content/"));
        assertTrue(MediaContentPaths.isContentPath("/api/v1/staff/listings/not-an-id/photos/x/content"));
    }

    /** listing-publish E06-S13 spec 5.6: the staff read of an image; which words name one is the use case's answer. */
    @Test
    void isContentPath_listingVariant_true() {
        for (String variant : List.of("thumbnail", "preview", "full", "thumbnail/", "extra")) {
            assertTrue(MediaContentPaths.isContentPath(PHOTO + "/content/" + variant), variant);
        }
    }

    @Test
    void isContentPath_lookalikesAndNull_false() {
        String listing = "/api/v1/staff/listings/01JLISTING0000000000000001";
        for (String path : List.of(PHOTO, PHOTO + "/", PHOTO + "/content/thumbnail/more", PHOTO + "/content//",
                listing + "/revisions/1/photos", listing + "/revisions/1/photos/01JPHOTO1",
                listing + "/revisions/1/photos/01JPHOTO1/content", listing + "/photographers",
                listing + "/photos//content", "/prefix" + PHOTO + "/content", PHOTO + "/contents",
                "/api/v1/staff/survey-media/01M", "/api/v1/staff/survey-media/01M/content/thumb/more", "")) {
            assertFalse(MediaContentPaths.isContentPath(path), path);
        }
        assertFalse(MediaContentPaths.isContentPath(null));
    }
}
