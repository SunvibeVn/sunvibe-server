package vn.sunvibe.property.core.presentation.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import vn.sunvibe.property.core.presentation.validation.StorableText;

import java.math.BigDecimal;
import java.util.List;

/**
 * DTO - PropertyCreateRequest (Record)
 * <p>
 * Immutable data carrier for the create property request.
 * Its text names no value, nor does an image's: Spring MVC prints the body it read at DEBUG, and a title, a caption or an
 * address is the client's (SV-103).
 * The bounds are technical, not business rules: no brief gives a number. A text or a price is what its column holds, a
 * coordinate what exists on earth, the area at most what a survey records; the rest are ceilings of this request.
 */
public record PropertyCreateRequest(
        @NotBlank(message = "PropertyCode cannot be null")
        @Size(max = 50, message = "PropertyCode must be at most 50 characters")
        String propertyCode,

        @NotBlank(message = "Title cannot be null")
        @Size(max = 255, message = "Title must be at most 255 characters")
        @StorableText
        String title,

        @Size(max = 10000, message = "Description must be at most 10000 characters")
        @StorableText
        String description,

        // ==================== Location ====================
        @NotBlank(message = "Street cannot be null")
        @Size(max = 255, message = "Street must be at most 255 characters")
        @StorableText
        String street,

        @NotBlank(message = "Ward cannot be null")
        @Size(max = 100, message = "Ward must be at most 100 characters")
        @StorableText
        String ward,

        @NotBlank(message = "District cannot be null")
        @Size(max = 100, message = "District must be at most 100 characters")
        @StorableText
        String district,

        @Size(max = 100, message = "City must be at most 100 characters")
        @StorableText
        String city,  // Default: Da Nang

        @Size(max = 20, message = "PostalCode must be at most 20 characters")
        @StorableText
        String postalCode,

        @DecimalMin(value = "-90", message = "Latitude must be a number from -90 to 90")
        @DecimalMax(value = "90", message = "Latitude must be a number from -90 to 90")
        Double latitude,

        @DecimalMin(value = "-180", message = "Longitude must be a number from -180 to 180")
        @DecimalMax(value = "180", message = "Longitude must be a number from -180 to 180")
        Double longitude,

        // ==================== Property Details ====================
        @NotBlank(message = "PropertyType cannot be null")
        @Size(max = 50, message = "PropertyType must be at most 50 characters")
        String propertyType,

        @NotNull(message = "Bedrooms cannot be null")
        @Positive(message = "Bedrooms must be > 0")
        Integer bedrooms,

        @NotNull(message = "Bathrooms cannot be null")
        @Positive(message = "Bathrooms must be > 0")
        Integer bathrooms,

        @NotNull(message = "SquareMeters cannot be null")
        @Positive(message = "SquareMeters must be > 0")
        @DecimalMax(value = "99999.9", message = "SquareMeters must be at most 99999.9")
        Double squareMeters,

        // ==================== Price ====================
        @NotNull(message = "MonthlyPrice cannot be null")
        @DecimalMin(value = "1", message = "MonthlyPrice must be > 0")
        @DecimalMax(value = MAX_PRICE, message = "MonthlyPrice must be a whole number of at most 15 digits")
        @Digits(integer = 15, fraction = 0, message = "MonthlyPrice must be a whole number of at most 15 digits")
        @Schema(types = {"integer"}, format = "int64", minimum = "1", maximum = MAX_PRICE)
        BigDecimal monthlyPrice,

        @NotNull(message = "DepositPrice cannot be null")
        @DecimalMin(value = "1", message = "DepositPrice must be > 0")
        @DecimalMax(value = MAX_PRICE, message = "DepositPrice must be a whole number of at most 15 digits")
        @Digits(integer = 15, fraction = 0, message = "DepositPrice must be a whole number of at most 15 digits")
        @Schema(types = {"integer"}, format = "int64", minimum = "1", maximum = MAX_PRICE)
        BigDecimal depositPrice,

        @NotNull(message = "MinRentMonths cannot be null")
        @Min(value = 1, message = "MinRentMonths must be >= 1")
        Integer minRentMonths,

        // ==================== Ownership ====================
        @Schema(description = "The owner's user id (required). The owner must be able to sign in and must not hold a "
                + "staff or admin role; the owner gets the OWNER role if missing. The caller is never the owner by default.")
        @NotBlank(message = "OwnerId is required.")
        @Size(max = 36, message = "OwnerId must be at most 36 characters")
        @StorableText
        String ownerId,

        // ==================== Additional Data ====================
        @Size(max = MAX_LIST, message = "RuleCategories must hold at most 100 items")
        List<@NotNull(message = "A rule category cannot be null") Integer> ruleCategories,    // IDs of rule categories
        @Size(max = MAX_LIST, message = "AmenityTypes must hold at most 100 items")
        List<@NotNull(message = "An amenity type cannot be null") Integer> amenityTypes,      // IDs of amenity types
        @Size(max = MAX_LIST, message = "Images must hold at most 100 items")
        List<@NotNull(message = "An image cannot be null") @Valid PropertyImageRequest> images
) {

    /** A technical ceiling, not a business rule: no brief gives a number for these lists. */
    private static final int MAX_LIST = 100;
    /** What NUMERIC(15,0) holds, in whole VND: 5000000.5 and 5000000.0 are refused, not rounded. */
    private static final String MAX_PRICE = "999999999999999";

    /**
     * Compact constructor - validation logic
     */
    public PropertyCreateRequest {
        // City defaults to "Da Nang" if not provided
        if (city == null || city.isBlank()) {
            city = "Đà Nẵng";
        }

        // Empty list instead of null
        if (ruleCategories == null) {
            ruleCategories = List.of();
        }
        if (amenityTypes == null) {
            amenityTypes = List.of();
        }
        if (images == null) {
            images = List.of();
        }
    }

    /**
     * Convenience constructor with default city
     */
    public PropertyCreateRequest(String propertyCode, String title, String description,
                                 String street, String ward, String district,
                                 String postalCode, Double latitude, Double longitude,
                                 String propertyType, Integer bedrooms, Integer bathrooms,
                                 Double squareMeters, BigDecimal monthlyPrice,
                                 BigDecimal depositPrice, Integer minRentMonths,
                                 String ownerId, List<Integer> ruleCategories,
                                 List<Integer> amenityTypes, List<PropertyImageRequest> images) {
        this(propertyCode, title, description, street, ward, district, "Đà Nẵng",
                postalCode, latitude, longitude, propertyType, bedrooms, bathrooms,
                squareMeters, monthlyPrice, depositPrice, minRentMonths, ownerId,
                ruleCategories, amenityTypes, images);
    }

    @Override
    public String toString() {
        return "PropertyCreateRequest[hidden]";
    }

    /**
     * Record DTO cho image request
     */
    public record PropertyImageRequest(
            @NotBlank(message = "ImageUrl cannot be null")
            @Size(max = 2048, message = "ImageUrl must be at most 2048 characters")
            @StorableText
            String imageUrl,

            @Size(max = 500, message = "ImageKey must be at most 500 characters")
            @StorableText
            String imageKey,

            @Size(max = 255, message = "Caption must be at most 255 characters")
            @StorableText
            String caption,

            boolean isPrimary,

            Integer displayOrder
    ) {
        /**
         * Compact constructor
         */
        public PropertyImageRequest {
            if (displayOrder == null) {
                displayOrder = 0;
            }
        }

        @Override
        public String toString() {
            return "PropertyImageRequest[hidden]";
        }
    }
}