package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** The active staff a photo may name as its photographer (listing-publish US-3 AC-2; E06-S11 spec 4.6). */
@Schema(name = "ListingPhotographers")
public record ListingPhotographersResponse(
        @ArraySchema(arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "In name order, at most 500"))
        List<ListingPhotographerItemResponse> items) {
}
