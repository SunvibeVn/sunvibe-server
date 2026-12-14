package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import vn.sunvibe.listing.core.domain.model.listing.ListingUrlWords;

import java.time.LocalDate;

/**
 * The anonymous answer about a listing (listing-publish E06-S7 spec section 4.1, E06S7-D6; listing-publish BR-14 without
 * photos; ADR-012 decision 1): the public columns of its publication row, the URL words built from its type, bedrooms
 * and ward (listing-publish E06-S7 spec E06S7-D2(b)), the catalog's province and ward names and ward kind for its codes
 * (listing-detail E07-S1 spec E07S1-D2, a named departure from ADR-012 decision 1), and the date of its latest valid
 * confirmation (KT-3), and the KT-1 date of the latest PASSED visit among the unit's usable intakes (listing-detail
 * E07-S3 spec E07S3-D9). The terms and the features in the staff schemas, which hold public data only. Never an id, the
 * digest, a state, a reason or a time of day; {@code ListingPublicResponseFieldsTest} holds the list.
 */
@Schema(name = "ListingPublic")
public record ListingPublicResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The public code, TD- and two groups of four")
        String code,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"LONG_TERM_RENT"})
        String transactionType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, allowableValues = {"HOUSE",
                "WHOLE_BUILDING", "VILLA", "HOMESTAY", "CONDOTEL", "APARTMENT"}, description = "Null on a legacy property")
        String propertyType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true)
        String provinceCode,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The province and ward codes are set together from the catalog, or both null")
        String wardCode,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, pattern = ListingUrlWords.PATTERN,
                description = "The URL words: type, bedrooms and ward, lower-case ASCII; empty when no part has a value")
        String urlWords,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The catalog's name of the province; null exactly when provinceCode is")
        String provinceName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The catalog's name of the ward, without its kind word; null exactly when wardCode is")
        String wardName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                allowableValues = {"WARD", "COMMUNE", "SPECIAL_ZONE"},
                description = "The ward's kind; null exactly when wardCode is")
        String wardType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int32")
        int bedrooms,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "int32")
        int bathrooms,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "double")
        double areaSqm,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        ListingTermsResponse terms,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String title,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String description,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        ListingFeaturesResponse features,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The Vietnam-time date the shown version was put live (listing BR-6 group 9)")
        LocalDate liveOn,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The Vietnam-time date of the latest valid confirmation of the information")
        LocalDate lastConfirmedOn,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "KT-1: the Vietnam date of the latest visit with a PASSED checklist among the unit's"
                        + " USABLE intakes (listing BR-11); null when none holds")
        LocalDate surveyVisitedOn) {

    @Override
    public String toString() {
        return "ListingPublicResponse[hidden]";
    }
}
