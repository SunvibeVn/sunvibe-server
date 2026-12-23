package vn.sunvibe.listing.core.presentation.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import vn.sunvibe.listing.core.presentation.validation.DistinctPhotoIds;

import java.util.List;

/**
 * The order and the cover of a Draft's photos (listing-publish US-3, BR-5; E06-S13 spec 4.1): both properties are
 * present, only the cover may be null, and each broken rule is answered once, by the name of its property. Unknown
 * properties are ignored.
 */
@Schema(name = "ListingPhotoArrangementRequest")
public record ListingPhotoArrangementRequest(
        @JsonProperty(required = true) @NotNull @Size(min = 1, max = 20) @DistinctPhotoIds
        @ArraySchema(minItems = 1, maxItems = 20, arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Every photo the Draft holds now, each once, in the order they are shown"))
        List<String> photoIds,
        @JsonProperty(required = true) @Pattern(regexp = ListingPhotoArrangementRequest.ID)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The cover, one of photoIds; null for no cover yet")
        String coverPhotoId) {

    /** The form of a photo's id. */
    static final String ID = "[0-9A-Z]{26}";

    /**
     * The cover is one of the listed photos; an entry "coverListed". A missing or empty list and a malformed cover have
     * their own entry, so they pass here.
     */
    @AssertTrue
    private boolean isCoverListed() {
        return photoIds == null || photoIds.isEmpty() || coverPhotoId == null || !coverPhotoId.matches(ID)
                || photoIds.contains(coverPhotoId);
    }
}
