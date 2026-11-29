package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * The open takedown marks of a listing (listing-publish BR-7, BR-12, US-1 AC-6; E06-S9 spec section 4.3): the count, the
 * one an approval checks, and the marks only when {@code detailsShown}. Its text names counts only.
 */
@Schema(name = "ListingTakedownMarks")
public record ListingTakedownMarksResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int32", minimum = "0")
        int count,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The caller may read the marks' reasons"
                + " (SALE_LEADER, SALES_MANAGER, ADMIN, LISTING_REVIEWER)")
        boolean detailsShown,
        @ArraySchema(arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Empty unless"
                + " detailsShown; in taken-down time order"))
        List<ListingTakedownMarkResponse> marks) {

    @Override
    public String toString() {
        return "ListingTakedownMarksResponse[" + count + ", " + detailsShown + "]";
    }
}
