package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import vn.sunvibe.listing.core.domain.model.listing.ListingUrlWords;

import java.time.Instant;

/**
 * One shown listing of the sitemap feed (listing-detail E07-S4 spec 4.1): what its page's address, its last change and its
 * place on an area page need, and nothing else: no id, title, price or name (listing-detail BR-15).
 */
public record ListingSitemapEntryResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The public code, TD- and two groups of four")
        String code,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, pattern = ListingUrlWords.PATTERN,
                description = "The URL words: type, bedrooms and ward, lower-case ASCII; empty when no part has a value")
        String urlWords,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "When the listing's public data last changed or it was last shown again")
        Instant lastChangedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true)
        String provinceCode,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The province and ward codes are set together from the catalog, or both null")
        String wardCode) {

    @Override
    public String toString() {
        return "ListingSitemapEntryResponse[hidden]";
    }
}
