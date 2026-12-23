package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * A revision's photos, the unit's photo permission and whether the caller may add a photo now (listing-publish US-3
 * AC-1, AC-4; E06-S11 spec 4.5, E06-S13 spec 4.3).
 */
@Schema(name = "ListingRevisionPhotos")
public record ListingRevisionPhotosResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int32")
        int revisionNo,
        @ArraySchema(arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Of a Draft, the photos it holds now, the ones still waiting for their bytes included; of"
                        + " any other revision, the received ones; at most 20, in the Sale's order: a photo without a"
                        + " place comes last, by the time it was added"))
        List<ListingPhotoItemResponse> photos,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        ListingPhotoConsentResponse consent,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int32",
                description = "The most photos a revision takes")
        int limit,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The caller is the assigned Sale, the revision is a Draft below the limit, uploads are"
                        + " switched on and not paused, and the permission allows photos; the create decides again")
        boolean mayUpload,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Uploads are switched on and paused for everybody now; then mayUpload is false")
        boolean intakePaused,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Whether the images of the photos are served now (readListingPhotoContent); while false ask"
                        + " for none")
        boolean servingEnabled) {
}
