package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** What a revision changes in the photos of the live revision (listing-publish US-4 AC-2, BR-7; E06-S13 spec 4.8). */
@Schema(name = "ListingPhotoDifference")
public record ListingPhotoDifferenceResponse(
        @ArraySchema(arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The photos of the"
                + " asked revision that the live one does not have, in the asked revision's order"))
        List<String> addedPhotoIds,
        @ArraySchema(arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The photos of the"
                + " live revision that the asked one does not have, in the live revision's order"))
        List<String> removedPhotoIds,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Another cover, or a cover on one side only")
        boolean coverChanged,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The photos both revisions have stand in another order")
        boolean orderChanged) {
}
