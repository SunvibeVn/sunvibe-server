package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What the unit's current photo permission allows, and whether the unit may be advertised at all (listing-publish US-3
 * AC-1, BR-5; E06-S11 spec 4.1, E06-S13 spec 4.3): all false when the agreement answers nothing.
 */
@Schema(name = "ListingPhotoConsent")
public record ListingPhotoConsentResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Listing photos of the unit are allowed")
        boolean interior,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Photos of the outside are allowed too")
        boolean exterior,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The unit may be advertised now at all; when false, interior and exterior are false too,"
                        + " whatever the photo consent says")
        boolean advertisingAllowed) {
}
