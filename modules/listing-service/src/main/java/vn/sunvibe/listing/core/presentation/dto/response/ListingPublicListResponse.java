package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * One page of the anonymous list of shown listings (listing-search E07-S13 spec section 3, E07S13-D7): at most 20 cards,
 * in the order asked for (listing-search BR-4); the count of the shown listings that match the filters up to 1,000,
 * whether there are more, and whether a next page exists.
 */
@Schema(name = "ListingPublicList")
public record ListingPublicListResponse(
        @ArraySchema(arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The page's cards, 0 to 20, in the order asked for"), maxItems = 20)
        List<ListingPublicCardResponse> cards,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int32", minimum = "0", maximum = "1000",
                description = "The number of shown listings, counted up to 1,000")
        int count,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "True when more than 1,000 listings are shown, so count stopped at 1,000")
        boolean countCapped,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "True when a page after this one holds cards; never on page 50")
        boolean hasNext) {

    @Override
    public String toString() {
        return "ListingPublicListResponse[hidden]";
    }
}
