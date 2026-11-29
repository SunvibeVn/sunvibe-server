package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/**
 * One open takedown mark (listing-publish BR-7, BR-12; E06-S9 spec section 4.3): the earlier listing's code and the
 * urgent unpublish no approval has handled. Its text names no note and no name.
 */
@Schema(name = "ListingTakedownMark")
public record ListingTakedownMarkResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The earlier listing's public code")
        String listingCode,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"SUSPECTED_FRAUD", "COMPLAINT",
                "SERIOUS_DATA_ERROR", "OWNER_URGENT_REPORT"})
        String reasonGroup,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Private (listing BR-2)")
        String note,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        Instant takenDownAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The display name of who took it down; null when the directory names nobody")
        String takenDownByName) {

    @Override
    public String toString() {
        return "ListingTakedownMarkResponse[hidden]";
    }
}
