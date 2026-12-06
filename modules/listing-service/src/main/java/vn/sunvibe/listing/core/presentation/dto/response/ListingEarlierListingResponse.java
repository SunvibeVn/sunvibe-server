package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * One listing a reviewer weighs beside a listing (listing-publish BR-7, US-4 AC-2; E06-S9 spec section 4.4): its code,
 * its unit's code for another unit, its effective state, its archive and its takedowns. No listing, user or agreement id.
 * Its text names no note and no name.
 */
@Schema(name = "ListingEarlierListing")
public record ListingEarlierListingResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The public code, TD-XXXX-XXXX")
        String code,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The unit's code; set for the property's other units, null for the listing's own unit")
        String unitCode,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"UNPUBLISHED", "PUBLISHED", "PAUSED",
                "URGENTLY_UNPUBLISHED", "ARCHIVED"}, description = "The effective state")
        String state,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "Its archive; null unless it reads as archived")
        ListingEarlierArchiveResponse archive,
        @ArraySchema(arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Newest first, at"
                + " most 10"))
        List<ListingEarlierTakedownResponse> takedowns,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "More takedowns than shown")
        boolean moreTakedowns) {

    @Override
    public String toString() {
        return "ListingEarlierListingResponse[" + code + ", " + state + "]";
    }
}
