package vn.sunvibe.listing.core.application.shared;

import java.time.Duration;

/**
 * The listing photo settings {@code app.listing.media} (listing-publish E06-S11 spec 5.6), read and checked once at
 * start-up; a blank text is null here. Of the times of spec 3.5 the upload's start and its claim belong to
 * {@link vn.sunvibe.listing.core.domain.model.photo.ListingPhoto}, the 60 seconds without a byte are the container's
 * read timeout, and the body's own is {@link #BODY_TIME}; none of them is configured.
 *
 * @param uploadEnabled     whether a photo may be created and its bytes sent: off in every committed profile
 * @param servingEnabled    whether staff may read the images of a photo: on, and turned off only in an incident (E06-S13
 *                          spec 5.6)
 * @param localRootOrNull   the folder of the {@code local} store
 * @param spoolDirOrNull    the private folder a body passes through before it is stored
 * @param bodiesPerInstance how many bodies one instance takes at a time
 */
public record ListingPhotoSettings(boolean uploadEnabled, boolean servingEnabled, StoreKind store,
                                   String localRootOrNull, String spoolDirOrNull, S3 s3, int bodiesPerInstance) {

    /** listing-publish E06-S11 spec 3.5: the whole body arrives within 10 minutes of its claim. */
    public static final Duration BODY_TIME = Duration.ofMinutes(10);

    /** Where the bytes go: nowhere, a local folder (dev, test and lan only) or an S3 service. */
    public enum StoreKind {
        NONE, LOCAL, S3
    }

    /** The listing's own service, buckets and keys; survey photos have theirs. */
    public record S3(String endpointOrNull, String region, String quarantineBucketOrNull, String mediaBucketOrNull,
                     String accessKeyIdOrNull, String secretAccessKeyOrNull) {

        /** The keys, buckets and endpoint are not printed. */
        @Override
        public String toString() {
            return "S3[region=" + region + "]";
        }
    }

    /** The folders are not printed. */
    @Override
    public String toString() {
        return "ListingPhotoSettings[uploadEnabled=" + uploadEnabled + ", servingEnabled=" + servingEnabled + ", store="
                + store + ", bodiesPerInstance=" + bodiesPerInstance + "]";
    }
}
