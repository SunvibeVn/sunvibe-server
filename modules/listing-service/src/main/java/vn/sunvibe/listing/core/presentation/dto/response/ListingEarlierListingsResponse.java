package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * The listings a reviewer weighs beside a listing (listing-publish BR-7, US-4 AC-2; E06-S9 spec section 4.4): the earlier
 * listings of its unit and mode and the property's other units' listings that are urgently unpublished or left an open
 * mark, each at most 20. Its text names counts only.
 */
@Schema(name = "ListingEarlierListings")
public record ListingEarlierListingsResponse(
        @ArraySchema(arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Newest first, at"
                + " most 20"))
        List<ListingEarlierListingResponse> earlier,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        boolean hasMoreEarlier,
        @ArraySchema(arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "At most 20"))
        List<ListingEarlierListingResponse> otherUnits,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        boolean hasMoreOtherUnits) {

    @Override
    public String toString() {
        return "ListingEarlierListingsResponse[" + earlier.size() + ", " + otherUnits.size() + "]";
    }
}
