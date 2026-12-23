package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One staff member a photo may name as its photographer (listing-publish US-3 AC-2; E06-S11 spec 4.6): the id and the
 * display name, and no role, phone, e-mail or account state. Its text names nobody.
 */
@Schema(name = "ListingPhotographer")
public record ListingPhotographerItemResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String userId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String displayName) {

    /** The names never reach a log. */
    @Override
    public String toString() {
        return "ListingPhotographerItemResponse[hidden]";
    }
}
