package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What a stop command and the archive answer (listing-publish E06-S8 spec sections 4.1 to 4.4, E06S8-D5, D6; E06-S9 spec
 * section 4.1).
 */
@Schema(name = "ListingStateChange")
public record ListingStateChangeResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String listingId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"UNPUBLISHED", "PUBLISHED", "PAUSED",
                "URGENTLY_UNPUBLISHED", "ARCHIVED"}, description = "The listing's state after the command; a return to"
                + " Unpublished whose try put a revision live answers PUBLISHED; an archive answers ARCHIVED")
        String state,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int64",
                description = "The listing's new data version")
        long dataVersion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, format = "int32",
                description = "The revision the resume's or the reinstatement's try put live; null when none went live")
        Integer wentLiveRevisionNo) {
}
