package vn.sunvibe.listing.core.presentation.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import vn.sunvibe.listing.core.presentation.validation.IsoCalendarDate;
import vn.sunvibe.listing.core.presentation.validation.StorableListingCaption;

/**
 * A photo of a Draft, recorded before its bytes are sent (listing-publish US-3 AC-2, BR-5; E06-S11 spec 4.1): every
 * property is present, only the caption may be null, and a property that breaks its rule is answered by its name.
 * Unknown properties are ignored. The body is at most 16 KiB, which bounds the caption before it is normalized. Its
 * text names no caption.
 */
@Schema(name = "ListingPhotoCreateRequest")
public record ListingPhotoCreateRequest(
        @JsonProperty(required = true) @NotNull @Pattern(regexp = "[0-9A-HJKMNP-TV-Z]{26}")
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "A ULID the client makes once per photo: the"
                + " same key with the same body answers the same photo (200)")
        String uploadKey,
        @JsonProperty(required = true) @NotNull @Pattern(regexp = "[0-9A-Za-z-]{1,64}")
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The staff member who took the photo, one of"
                + " getListingPhotographers")
        String photographerId,
        @JsonProperty(required = true) @NotNull @IsoCalendarDate
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "date",
                description = "The day the photo was taken, Vietnam time: today or at most 60 days before")
        String capturedOn,
        @JsonProperty(required = true) @NotNull
        @Pattern(regexp = "LIVING_ROOM|BEDROOM|KITCHEN|BATHROOM|BALCONY|COMMON_AREA|EXTERIOR|OTHER")
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"LIVING_ROOM", "BEDROOM", "KITCHEN",
                "BATHROOM", "BALCONY", "COMMON_AREA", "EXTERIOR", "OTHER"},
                description = "The space the photo shows; EXTERIOR needs the exterior photo permission")
        String spaceLabel,
        @JsonProperty(required = true) @StorableListingCaption
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "At most 100 characters (code points after NFC, trimmed) on one line, no control or"
                        + " format character; null or blank is none")
        String caption,
        @JsonProperty(required = true) @NotNull @AssertTrue
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Stated by the caller: the photo was taken at"
                + " this unit; must be true")
        Boolean takenAtUnit,
        @JsonProperty(required = true) @NotNull @AssertTrue
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Stated by the caller: nobody lived in the"
                + " unit when the photo was taken; must be true")
        Boolean unitUnoccupied,
        @JsonProperty(required = true) @NotNull @AssertTrue
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Stated by the caller: the photo permission"
                + " was in force when the photo was taken; must be true")
        Boolean takenWhilePermitted,
        @JsonProperty(required = true) @NotNull @Min(1) @Max(ListingPhotoCreateRequest.MAX_SIZE_BYTES)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int64",
                description = "The size of the file that will be sent, at most 20 MiB")
        Long sizeBytes,
        @JsonProperty(required = true) @NotNull @Pattern(regexp = "[0-9a-f]{64}")
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The SHA-256 of that file, 64 lower-case hexadecimal characters")
        String contentSha256) {

    /** 20 MiB, the bound the domain keeps ({@code ListingPhoto.MAX_SIZE_BYTES}). */
    static final long MAX_SIZE_BYTES = 20L * 1024 * 1024;

    /** listing-publish E06-S11 S11-AC-7: never the caption. */
    @Override
    public String toString() {
        return "ListingPhotoCreateRequest[hidden]";
    }
}
