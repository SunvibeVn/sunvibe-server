package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * One answer of the sitemap feed (listing-detail E07-S4 spec 4.1): shown listings only, by code, and the code to ask on
 * with. Both are the same whether or not hidden listings exist (E07S4-D8).
 */
public record ListingSitemapEntriesResponse(
        @ArraySchema(arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The first 250 shown listings after the code asked with, by code, or all of them when there"
                        + " are fewer"), maxItems = 250)
        List<ListingSitemapEntryResponse> entries,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The code of the last entry when more shown listings follow it: ask again with it; null on"
                        + " the last page")
        String nextAfter) {

    @Override
    public String toString() {
        return "ListingSitemapEntriesResponse[hidden]";
    }
}
