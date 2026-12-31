package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One photo of the staff preview (listing-publish E06-S14 spec 4.1): its id, by which the caller reads its image as staff
 * do, whether it is the cover and its caption. Neither its space nor its photographer (listing-publish BR-14).
 */
@Schema(name = "ListingPublicPreviewPhoto")
public record ListingPublicPreviewPhotoResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The photo's id; its image is read from .../photos/{photoId}/content/{variant}")
        String photoId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "True for exactly one photo of the list")
        boolean cover,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "Null for none")
        String caption) {

    /** A caption never reaches a log through this text (SV-388 item 4). */
    @Override
    public String toString() {
        return "ListingPublicPreviewPhotoResponse[" + photoId + "]";
    }
}
