package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The answer of the code lookup (listing-detail E07-S15b spec 3.2, E07S15b-D3): a found listing, no match, or an owner
 * request code. A code no listing holds and a listing outside the caller's scope give the same body,
 * {@code {"outcome":"NO_MATCH","listing":null}}.
 */
@Schema(name = "ListingCodeLookup")
public record ListingCodeLookupResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"FOUND", "NO_MATCH",
                "OWNER_REQUEST_CODE"}, description = "FOUND exactly when listing is not null")
        String outcome,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The found listing; null unless outcome is FOUND")
        ListingCodeLookupListingResponse listing) {

    /** Its listing holds a staff name (E07S15b-D20). */
    @Override
    public String toString() {
        return "[hidden]";
    }
}
