package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import vn.sunvibe.listing.core.domain.model.listing.ListingUrlWords;

import java.time.LocalDate;
import java.util.List;

/**
 * One card of the anonymous list of shown listings (listing-search E07-S13 spec section 3, E07S13-D6, a named departure
 * from ADR-012 decision 1): the public code, the URL words, the type, the catalog's province and ward names and ward
 * kind (no codes), the rooms and area, the rent and the mandatory fees in the staff schemas' shapes, the title, the date
 * of the latest valid confirmation, and the three living conditions of the live version as booleans (E07-S9 spec 4.2,
 * E07S9-D5). Never an id, a state, the deposit, the term, the period, the description, another feature, the live date or
 * a total.
 */
@Schema(name = "ListingPublicCard")
public record ListingPublicCardResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The public code, TD- and two groups of four")
        String code,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, pattern = ListingUrlWords.PATTERN,
                description = "The URL words: type, bedrooms and ward, lower-case ASCII; empty when no part has a value")
        String urlWords,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, allowableValues = {"HOUSE",
                "WHOLE_BUILDING", "VILLA", "HOMESTAY", "CONDOTEL", "APARTMENT"}, description = "Null on a legacy property")
        String propertyType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The catalog's name of the province; null only for a publication without a ward")
        String provinceName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The catalog's name of the ward, without its kind word; null only for a publication"
                        + " without a ward")
        String wardName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                allowableValues = {"WARD", "COMMUNE", "SPECIAL_ZONE"},
                description = "The ward's kind; null only for a publication without a ward")
        String wardType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int32")
        int bedrooms,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int32")
        int bathrooms,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "double")
        double areaSqm,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        ListingRentResponse monthlyRent,
        @ArraySchema(arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "0 to 20 fees, E05's order"))
        List<ListingFeeResponse> mandatoryFees,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String title,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The Vietnam-time date of the latest valid confirmation of the information")
        LocalDate lastConfirmedOn,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "True when the live version says that the landlord does not live here")
        boolean noSharedLandlord,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "True when the live version says that the hours"
                + " are free: no curfew, and nobody watches comings and goings; false says nothing about the hours")
        boolean flexibleHours,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "True when the live version allows pets; false"
                + " both when it does not and when it does not say")
        boolean petsAllowed) {

    @Override
    public String toString() {
        return "ListingPublicCardResponse[hidden]";
    }
}
