package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * The listing the code lookup found (listing-detail E07-S15b spec 3.2, E07S15b-D4, D6, D9): its state and verdict as the
 * internal list answers them, its place from the catalog, and its current Sale's name. Internal to staff: no staff id, no
 * real location, no owner data, no history and no line or wording to say (E07S15b-D14). Its text names no field, since
 * it holds a staff name.
 */
@Schema(name = "ListingCodeLookupListing")
public record ListingCodeLookupListingResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The listing's id, for the workspace links")
        String listingId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The listing code, TD-XXXX-XXXX")
        String code,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, allowableValues = {"HOUSE",
                "WHOLE_BUILDING", "VILLA", "HOMESTAY", "CONDOTEL", "APARTMENT"},
                description = "From the publication, else the unit; null when neither gives one")
        String propertyType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The catalog's ward name; null when the catalog does not hold the ward in its province")
        String wardName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                allowableValues = {"WARD", "COMMUNE", "SPECIAL_ZONE"},
                description = "The catalog's ward kind; null exactly when wardName is")
        String wardType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The catalog's province name; null exactly when wardName is")
        String provinceName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"UNPUBLISHED", "PUBLISHED", "PAUSED",
                "URGENTLY_UNPUBLISHED", "ARCHIVED"},
                description = "The effective state, as the internal list's: ARCHIVED also once the agreement has ended")
        String state,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The internal list's verdict: the listing"
                + " meets every display condition now and has public data. It reads neither the API's switch"
                + " app.listing.public-read.enabled nor the web app's switch")
        boolean visible,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "As the internal list's: false only when a"
                + " fact of a listing not ARCHIVED could not be read")
        boolean conditionsRead,
        @ArraySchema(schema = @Schema(allowableValues = {"LISTING_STATE", "ADVERTISING_RIGHT", "TERMS_NOT_IN_EFFECT",
                "UNIT_NOT_AVAILABLE", "FRESHNESS"}), arraySchema = @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "What stops the live revision from being shown, as the internal list's"))
        List<String> reasons,
        @ArraySchema(schema = @Schema(allowableValues = {"NO_AGREEMENT", "NOT_IN_EFFECT", "NOT_STARTED", "SUSPENDED",
                "ENDED", "BASIS", "PROPERTY", "UNIT", "OWNER"}), arraySchema = @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "E05's reason groups, as the internal list's; empty unless reasons holds"
                        + " ADVERTISING_RIGHT"))
        List<String> reasonGroups,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The current Sale's display name; null when the listing has none or the directory does"
                        + " not know it")
        String assignedSaleName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The caller is the current Sale")
        boolean assignedToViewer) {

    /** It holds a staff name (E07S15b-D20). */
    @Override
    public String toString() {
        return "[hidden]";
    }
}
