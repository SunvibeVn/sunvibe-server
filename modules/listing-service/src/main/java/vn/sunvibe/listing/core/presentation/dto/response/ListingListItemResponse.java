package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * One listing of the internal list (listing-publish US-7 AC-5, BR-11; E06-S16a spec 4.3, E06S16a-D2, D3): its effective
 * state and the verdict of its display conditions now. Internal to staff; its text names no reason or group.
 */
@Schema(name = "ListingListItem")
public record ListingListItemResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String listingId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The listing's public code")
        String code,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"UNPUBLISHED", "PUBLISHED", "PAUSED",
                "URGENTLY_UNPUBLISHED", "ARCHIVED"},
                description = "The effective state: ARCHIVED also once the agreement has ended")
        String state,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        Instant createdAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "True when the listing meets every display"
                + " condition now and has public data. It does not read the API's switch"
                + " app.listing.public-read.enabled nor the web app's switch: while either is off, the public read"
                + " answers 404 for a listing that reads true here")
        boolean visible,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "False only for a row not ARCHIVED whose"
                + " facts could not be read: its reasons then hold LISTING_STATE alone, or nothing when PUBLISHED")
        boolean conditionsRead,
        @ArraySchema(schema = @Schema(allowableValues = {"LISTING_STATE", "ADVERTISING_RIGHT", "TERMS_NOT_IN_EFFECT",
                "UNIT_NOT_AVAILABLE", "FRESHNESS"}), arraySchema = @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "What stops the live revision from being shown, in this order, as in ListingDisplayAnswer;"
                        + " LISTING_STATE alone for an ARCHIVED row"))
        List<String> reasons,
        @ArraySchema(schema = @Schema(allowableValues = {"NO_AGREEMENT", "NOT_IN_EFFECT", "NOT_STARTED", "SUSPENDED",
                "ENDED", "BASIS", "PROPERTY", "UNIT", "OWNER"}), arraySchema = @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "E05's reason groups, in E05's order; empty unless reasons holds ADVERTISING_RIGHT"))
        List<String> reasonGroups,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Reconfirmation is due (listing-publish"
                + " BR-10). Always false for an ARCHIVED row, which Listings to reconfirm leaves out, unlike"
                + " ListingFreshness.reconfirmationDue")
        boolean reconfirmationDue,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "An earlier listing of the unit and mode"
                + " left an urgent unpublish no approval has handled, as in ListingReviewQueueItem")
        boolean takedownMarked,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, format = "date",
                description = "E05's end date of the agreement, as its review answer gives it; null without one")
        LocalDate agreementEndDate) {

    /** Its text names no reason or group (listing-publish BR-17), as {@link ListingDisplayAnswerResponse} does. */
    @Override
    public String toString() {
        return "ListingListItemResponse[hidden]";
    }
}
