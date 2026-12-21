package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;

/**
 * One photo of a revision for staff (listing-publish US-3 AC-2; E06-S11 spec 4.1): its details and how far its upload
 * has come, never its bytes, a link to them or where they are stored. Its text names no caption or name.
 */
@Schema(name = "ListingPhotoItem")
public record ListingPhotoItemResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String photoId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"AWAITING_CONTENT", "RECEIVED"},
                description = "AWAITING_CONTENT until the bytes were received")
        String status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"LIVING_ROOM", "BEDROOM", "KITCHEN",
                "BATHROOM", "BALCONY", "COMMON_AREA", "EXTERIOR", "OTHER"})
        String spaceLabel,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "Null for none")
        String caption,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "date",
                description = "The day the photo was taken, Vietnam time")
        LocalDate capturedOn,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String photographerId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The photographer's display name; null for an account the directory does not know")
        String photographerName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        Instant addedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "Until when the upload of the bytes may start; null once they were received")
        Instant uploadDeadline,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int64")
        long sizeBytes) {

    /** listing-publish E06-S11 S11-AC-7: never the caption or a name. */
    @Override
    public String toString() {
        return "ListingPhotoItemResponse[hidden]";
    }
}
