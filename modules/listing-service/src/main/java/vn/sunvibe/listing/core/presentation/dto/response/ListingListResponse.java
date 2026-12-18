package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * One answer of the internal listing list (listing-publish US-7 AC-5; E06-S16a spec 4.3, E06S16a-D4): at most 50 rows of
 * the caller's scope, newest listing id first.
 */
@Schema(name = "ListingList")
public record ListingListResponse(
        @ArraySchema(arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "At most 50 rows of the caller's scope that match every filter, newest listing id first"))
        List<ListingListItemResponse> items,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "More rows may match after the last one this answer read")
        boolean hasMore,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The cursor of the next answer: the 50th row's id when a 51st matched; null when the"
                        + " listings ended. When 1,000 listings were read first: the last listing read for a caller who"
                        + " reads every listing, the last row's id for any other caller, or null when this answer has no"
                        + " row, so hasMore without nextCursor asks for narrower filters")
        String nextCursor) {
}
