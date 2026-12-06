package vn.sunvibe.listing.core.presentation.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.listing.core.application.usecase.ListingTakedownQueryUseCase;
import vn.sunvibe.listing.core.presentation.converter.ListingTakedownConverter;
import vn.sunvibe.listing.core.presentation.dto.response.ListingEarlierListingsResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingTakedownMarksResponse;
import vn.sunvibe.listing.core.presentation.resolver.ListingViewerResolver;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

/**
 * What earlier urgent unpublishes of a unit say about a listing (listing-publish US-1 AC-6, US-4 AC-2, BR-7, BR-12;
 * E06-S9 spec sections 4.3, 4.4, E06S9-D2, D10, D12): the takedown-mark read and the earlier-listings read. Each
 * operation carries its role gate; the scope is checked in the use case. Every path runs without open-in-view (ADR-012
 * decision 8). Nothing here is public.
 */
@RestController
@RequestMapping(ListingController.PATH)
@RequiredArgsConstructor
@Tag(name = "Listing")
public class ListingTakedownController {

    private static final String NOT_FOUND = "NOT_FOUND: the listing does not exist, the id is malformed, or the caller"
            + " may not read it: one answer for all three";

    private final ListingTakedownQueryUseCase queries;
    private final ListingViewerResolver viewers;
    private final ListingTakedownConverter converter;

    /** listing-publish US-1 AC-6, BR-12 (E06S9-D2, D10): the listing read's gate and scope; the details by role. */
    @GetMapping("/{listingId}/takedown-marks")
    @PreAuthorize("hasAnyRole('SALE','SALE_LEADER','SALES_MANAGER','ADMIN','LISTING_REVIEWER')")
    @Operation(operationId = "getListingTakedownMarks", summary = "The open takedown marks of a listing: urgent"
            + " unpublishes of earlier listings of its unit and mode that no approval has handled")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The count, the one an approval checks; the marks' code,"
                    + " reason group, note, time and actor's name only for SALE_LEADER, SALES_MANAGER, ADMIN and"
                    + " LISTING_REVIEWER (detailsShown)"),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "FORBIDDEN: the caller holds none of SALE, SALE_LEADER,"
                    + " SALES_MANAGER, ADMIN, LISTING_REVIEWER; the same for every id",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = NOT_FOUND,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = "INTERNAL_ERROR",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ListingTakedownMarksResponse marks(@PathVariable("listingId") String listingId) {
        return converter.toResponse(queries.marks(listingId, viewers.current()));
    }

    /** listing-publish US-4 AC-2, BR-7 (E06S9-D2, D12): reviewers and managers, every listing. */
    @GetMapping("/{listingId}/earlier-listings")
    @PreAuthorize("hasAnyRole('SALE_LEADER','SALES_MANAGER','ADMIN','LISTING_REVIEWER')")
    @Operation(operationId = "getListingEarlierListings", summary = "The earlier listings of a listing's unit and"
            + " mode, and the property's other units' listings urgently unpublished or with an open mark")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "At most 20 earlier listings, newest first, each with its"
                    + " state, archive and at most 10 takedowns; at most 20 listings of the property's other units"),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "FORBIDDEN: the caller holds none of SALE_LEADER,"
                    + " SALES_MANAGER, ADMIN, LISTING_REVIEWER; the same for every id",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: the listing does not exist or the id is"
                    + " malformed: one answer for both",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = "INTERNAL_ERROR",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ListingEarlierListingsResponse earlierListings(@PathVariable("listingId") String listingId) {
        return converter.toResponse(queries.earlierListings(listingId, viewers.current()));
    }
}
