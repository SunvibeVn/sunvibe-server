package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * One page of a listing's history (listing-publish US-10 AC-1; E06-S16a spec 4.3, E06S16a-D6): at most 50 rows, newest
 * first.
 */
@Schema(name = "ListingHistory")
public record ListingHistoryResponse(
        @ArraySchema(arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "At most 50 rows, newest first, then by row"))
        List<ListingHistoryItemResponse> items,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "More rows follow the last one")
        boolean hasMore,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The cursor of the next page; null when hasMore is false")
        String nextCursor) {
}
