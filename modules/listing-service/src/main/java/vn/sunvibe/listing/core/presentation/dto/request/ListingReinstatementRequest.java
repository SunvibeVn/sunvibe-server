package vn.sunvibe.listing.core.presentation.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import vn.sunvibe.listing.core.domain.model.listing.ReviewNote;
import vn.sunvibe.listing.core.presentation.validation.RequiredReviewNote;
import vn.sunvibe.listing.core.presentation.validation.StorableReviewNote;

/**
 * Reinstate an urgently unpublished listing (listing-publish US-8 AC-4, AC-5, BR-12; E06-S8 spec section 4.4, E06S8-D3;
 * plan E06S8-P5): the data version the caller read and the required note. No actor and no time: the server sets both.
 * Unknown properties are ignored. Its text names no note.
 */
@Schema(name = "ListingReinstatementRequest")
public record ListingReinstatementRequest(
        @NotNull @PositiveOrZero
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int64", minimum = "0",
                description = "The listing's data version the caller read (listing BR-3)")
        Long dataVersion,
        @RequiredReviewNote @Size(max = ReviewNote.EDGE_UNITS) @StorableReviewNote
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = ReviewNote.EDGE_UNITS,
                description = "Private. 1 to 1,000 characters (code points after NFC, trimmed), line feeds allowed, no"
                        + " other control or format character; blank is none, and none is refused")
        String note) {

    /** listing BR-2: never the note. */
    @Override
    public String toString() {
        return "ListingReinstatementRequest[hidden]";
    }
}
