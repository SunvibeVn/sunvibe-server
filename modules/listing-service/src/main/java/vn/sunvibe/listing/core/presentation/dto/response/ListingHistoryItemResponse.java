package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/**
 * One row of a listing's history (listing-publish US-10 AC-1; E06-S16a spec 4.3, E06S16a-D7, D8): the event, the
 * revision it acts on, who acted and when. No user id, reason, note or content.
 */
@Schema(name = "ListingHistoryItem")
public record ListingHistoryItemResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"CREATED", "REVISION_STARTED",
                "REVISION_SAVED", "TERMS_CAPTURED", "REVISION_SUBMITTED", "REVISION_WITHDRAWN", "FRESHNESS_RECORDED",
                "REVISION_APPROVED", "REVISION_RETURNED", "REVISION_REJECTED", "APPROVAL_CANCELLED", "REVISION_COPIED",
                "REVISION_PUT_LIVE", "REVISION_PUT_LIVE_ON_APPROVAL", "REVISION_PUT_LIVE_ON_CONFIRMATION",
                "REVISION_REPLACED", "LISTING_PAUSED", "LISTING_RESUMED", "LISTING_TAKEN_DOWN", "LISTING_REINSTATED",
                "REVISION_PUT_LIVE_ON_RESUME", "REVISION_PUT_LIVE_ON_REINSTATEMENT", "LISTING_ARCHIVED",
                "REVISION_CANCELLED_ON_ARCHIVE", "TAKEDOWN_MARKS_HANDLED", "PHOTO_ADDED", "PHOTO_REMOVED",
                "PHOTOS_ARRANGED"})
        String action,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, format = "int32",
                description = "The revision the event acts on; null on FRESHNESS_RECORDED, LISTING_PAUSED,"
                        + " LISTING_RESUMED, LISTING_TAKEN_DOWN, LISTING_REINSTATED and LISTING_ARCHIVED")
        Integer revisionNo,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"STAFF", "SYSTEM"},
                description = "SYSTEM for an automatic try or the system's archive")
        String actorType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The staff actor's display name; null for SYSTEM, for an account the directory does not"
                        + " know, and on LISTING_TAKEN_DOWN for a caller who is not SALE_LEADER, SALES_MANAGER, ADMIN or"
                        + " LISTING_REVIEWER")
        String actorName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        Instant occurredAt) {

    /** Without the actor's name, which no log line may hold (listing-publish US-10 AC-4). */
    @Override
    public String toString() {
        return "ListingHistoryItemResponse[action=" + action + ", revisionNo=" + revisionNo + ", actorType=" + actorType
                + ", occurredAt=" + occurredAt + "]";
    }
}
