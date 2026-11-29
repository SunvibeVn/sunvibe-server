package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/**
 * Whether and why a listing is archived (listing-publish US-9 AC-2, AC-3; E06-S9 spec section 4.2, E06S9-D12): the five
 * answers decide which fields are null. No user, listing or agreement id. Its text names no note.
 */
@Schema(name = "ListingArchive")
public record ListingArchiveResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Stored archived, or read as archived because its agreement ended or E05 no longer"
                        + " answers it")
        boolean archived,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, allowableValues = {"UNIT_LET",
                "CREATED_IN_ERROR", "ADVERTISING_ENDED", "OTHER", "AGREEMENT_ENDED"},
                description = "The archive's reason group; null when the listing is not archived or nobody recorded why")
        String reasonGroup,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "Private (listing BR-2): the person's note; null when none was given")
        String note,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The time the archive was stored; null until it is stored")
        Instant archivedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "True when the system archived it because its agreement ended; null when nobody recorded"
                        + " who")
        Boolean bySystem,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, allowableValues = {"UNPUBLISHED",
                "PUBLISHED", "PAUSED", "URGENTLY_UNPUBLISHED"},
                description = "The state the stored archive left; null until it is stored")
        String stateBefore,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "A hint for an unarchived listing: the caller may archive it; the command decides")
        boolean viewerMayArchive) {

    /** listing BR-2: never the note. */
    @Override
    public String toString() {
        return "ListingArchiveResponse[" + archived + ", " + reasonGroup + "]";
    }
}
