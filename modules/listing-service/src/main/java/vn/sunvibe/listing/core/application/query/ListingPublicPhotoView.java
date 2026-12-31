package vn.sunvibe.listing.core.application.query;

/**
 * Query View - one photo of a public listing (listing-publish E06-S14 spec 5.6; BR-14): the random name of its public
 * copy, the pixel sizes of its two files, whether it is the cover and its caption. Neither its space nor its own id: no
 * public answer names them.
 */
public record ListingPublicPhotoView(String imageId, int previewWidth, int previewHeight, int thumbnailWidth,
                                     int thumbnailHeight, boolean cover, String captionOrNull) {

    /** Neither a caption nor the name of a public copy reaches a log through this text (SV-388 item 4). */
    @Override
    public String toString() {
        return "ListingPublicPhotoView[cover=" + cover + "]";
    }
}
