package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * What stops a listing and what the caller may do about it (listing-publish US-8 AC-1 to AC-4, BR-12, BR-17; E06-S8
 * spec section 4.5, E06S8-D10). The hints are hints: the command decides. A listing read as archived has no record, no
 * revision number, every hint false and no reason. No user id. Its text names no note.
 */
@Schema(name = "ListingStops")
public record ListingStopsResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String listingId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"UNPUBLISHED", "PUBLISHED", "PAUSED",
                "URGENTLY_UNPUBLISHED", "ARCHIVED"}, description = "ARCHIVED also when the listing's agreement has"
                + " ended")
        String state,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int64",
                description = "The listing's data version a command sends back")
        long dataVersion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The open pause; null when none is open or the listing is archived")
        ListingStopsPauseResponse pause,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The open urgent unpublish; null when none is open or the listing is archived")
        ListingStopsTakedownResponse takedown,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, format = "int32",
                description = "The live revision; null when none is live or the listing is archived")
        Integer liveRevisionNo,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, format = "int32",
                description = "The Approved revision waiting; null when none waits or the listing is archived")
        Integer approvedRevisionNo,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Published and the caller is a manager or"
                + " the assigned Sale")
        boolean viewerMayPause,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Paused and the caller is a manager or the"
                + " assigned Sale")
        boolean viewerMayResume,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Unpublished, Published or Paused and the"
                + " caller is a manager, the assigned Sale or a listing reviewer")
        boolean viewerMayTakeDown,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Urgently unpublished and no reason below")
        boolean viewerMayReinstate,
        @ArraySchema(schema = @Schema(allowableValues = {"NOT_A_REVIEWER", "AUTHOR", "ASSIGNED_SALE"}),
                arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Why the caller may"
                        + " not reinstate, in this order; empty unless the listing is urgently unpublished"))
        List<String> reinstateNotEligibleReasons) {

    @Override
    public String toString() {
        return "ListingStopsResponse[" + listingId + ", " + state + ", " + dataVersion + "]";
    }
}
