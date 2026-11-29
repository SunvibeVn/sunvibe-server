package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/**
 * One urgent unpublish of an earlier listing (listing-publish BR-7, BR-12; E06-S9 spec section 4.4). Its text names no
 * note and no name.
 */
@Schema(name = "ListingEarlierTakedown")
public record ListingEarlierTakedownResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"SUSPECTED_FRAUD", "COMPLAINT",
                "SERIOUS_DATA_ERROR", "OWNER_URGENT_REPORT"})
        String reasonGroup,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Private (listing BR-2)")
        String note,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        Instant takenDownAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The display name of who took it down; null when the directory names nobody")
        String takenDownByName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "A reinstatement closed it")
        boolean reinstated,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "An approval handled it as a mark")
        boolean markHandled) {

    @Override
    public String toString() {
        return "ListingEarlierTakedownResponse[hidden]";
    }
}
