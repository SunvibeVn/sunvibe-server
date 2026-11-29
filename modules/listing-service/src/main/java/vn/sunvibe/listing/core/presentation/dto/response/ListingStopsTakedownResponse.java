package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/**
 * The open urgent unpublish of a listing (listing-publish US-8 AC-3, AC-4, BR-12; E06-S8 spec section 4.5). Its text
 * names no note.
 */
@Schema(name = "ListingStopsTakedown")
public record ListingStopsTakedownResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"SUSPECTED_FRAUD", "COMPLAINT",
                "SERIOUS_DATA_ERROR", "OWNER_URGENT_REPORT"})
        String reasonGroup,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Private (listing BR-2)")
        String note,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        Instant takenDownAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"UNPUBLISHED", "PUBLISHED", "PAUSED"},
                description = "The state a reinstatement returns the listing to")
        String stateBefore) {

    @Override
    public String toString() {
        return "ListingStopsTakedownResponse[hidden]";
    }
}
