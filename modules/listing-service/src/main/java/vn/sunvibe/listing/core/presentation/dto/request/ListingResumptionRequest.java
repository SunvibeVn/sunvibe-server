package vn.sunvibe.listing.core.presentation.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * Resume a Paused listing (listing-publish US-8 AC-2, AC-5; E06-S8 spec section 4.2, E06S8-D3: no reason): the data
 * version the caller read. Unknown properties are ignored.
 */
@Schema(name = "ListingResumptionRequest")
public record ListingResumptionRequest(
        @NotNull @PositiveOrZero
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int64", minimum = "0",
                description = "The listing's data version the caller read (listing BR-3)")
        Long dataVersion) {

    @Override
    public String toString() {
        return "ListingResumptionRequest[hidden]";
    }
}
