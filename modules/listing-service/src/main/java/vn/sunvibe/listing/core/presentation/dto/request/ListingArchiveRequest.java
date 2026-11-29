package vn.sunvibe.listing.core.presentation.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import vn.sunvibe.listing.core.domain.model.listing.ReviewNote;
import vn.sunvibe.listing.core.presentation.validation.StorableReviewNote;

/**
 * Archive a listing (listing-publish US-9 AC-2; E06-S9 spec section 4.1, E06S9-D3; plan E06S9-P5): the data version the
 * caller read, one of the four reason groups a person may give as a code checked against its closed list (the system's
 * {@code AGREEMENT_ENDED} is not one, so it is a field entry, never an unreadable body) and an optional note, blank being
 * none. No actor and no time: the server sets both. Unknown properties are ignored. Its text names no group and no note.
 */
@Schema(name = "ListingArchiveRequest")
public record ListingArchiveRequest(
        @NotNull @PositiveOrZero
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int64", minimum = "0",
                description = "The listing's data version the caller read (listing BR-3)")
        Long dataVersion,
        @NotNull @Pattern(regexp = "UNIT_LET|CREATED_IN_ERROR|ADVERTISING_ENDED|OTHER")
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"UNIT_LET", "CREATED_IN_ERROR",
                "ADVERTISING_ENDED", "OTHER"})
        String reasonGroup,
        @Size(max = ReviewNote.EDGE_UNITS) @StorableReviewNote
        @Schema(nullable = true, maxLength = ReviewNote.EDGE_UNITS,
                description = "Private. Optional: at most 1,000 characters (code points after NFC, trimmed), line feeds"
                        + " allowed, no other control or format character; blank is none")
        String note) {

    /** listing BR-2: never the note or the group. */
    @Override
    public String toString() {
        return "ListingArchiveRequest[hidden]";
    }
}
