package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/** The open pause of a listing (listing-publish US-8 AC-1, BR-12; E06-S8 spec section 4.5). Its text names no note. */
@Schema(name = "ListingStopsPause")
public record ListingStopsPauseResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"OWNER_DEFERRAL", "CONTENT_EDIT",
                "OTHER"})
        String reasonGroup,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Private (listing BR-2)")
        String note,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        Instant pausedAt) {

    @Override
    public String toString() {
        return "ListingStopsPauseResponse[hidden]";
    }
}
