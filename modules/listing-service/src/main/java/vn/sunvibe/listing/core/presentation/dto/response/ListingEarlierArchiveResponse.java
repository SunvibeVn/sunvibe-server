package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/** The archive of an earlier listing, by the archive read's answers (listing-publish E06-S9 spec section 4.4). */
@Schema(name = "ListingEarlierArchive")
public record ListingEarlierArchiveResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, allowableValues = {"UNIT_LET",
                "CREATED_IN_ERROR", "ADVERTISING_ENDED", "OTHER", "AGREEMENT_ENDED"},
                description = "Null when nobody recorded why")
        String reasonGroup,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The time the archive was stored; null until it is stored")
        Instant archivedAt) {
}
