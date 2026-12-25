package vn.sunvibe.listing.core.presentation.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.listing.core.application.usecase.ListingHistoryQueryUseCase;
import vn.sunvibe.listing.core.presentation.converter.ListingHistoryConverter;
import vn.sunvibe.listing.core.presentation.dto.response.ListingHistoryResponse;
import vn.sunvibe.listing.core.presentation.resolver.ListingViewerResolver;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

/**
 * The history of one listing (listing-publish US-10 AC-1; E06-S16a spec 4.2). The role gate admits the five staff
 * roles and the use case answers one 404 for a listing the caller may not read (listing BR-5). Each row names its
 * actor, except the actor of an urgent unpublish for a caller who may not read reviews (listing-publish E06S16a-D7);
 * no row carries a user id, reason or note. Nothing here is public and the read writes no log line.
 */
@RestController
@RequestMapping(ListingController.PATH)
@RequiredArgsConstructor
@Tag(name = "Listing")
public class ListingHistoryController {

    private final ListingHistoryQueryUseCase queries;
    private final ListingViewerResolver viewers;
    private final ListingHistoryConverter converter;

    @GetMapping("/{listingId}/history")
    @PreAuthorize("hasAnyRole('SALE','SALE_LEADER','SALES_MANAGER','ADMIN','LISTING_REVIEWER')")
    @Operation(operationId = "getListingHistory",
            summary = "What happened to a listing, newest first, 50 a page, with who acted")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "At most 50 rows, newest first, and the position to load"
                    + " more from; a cursor that names no row of this listing gives an empty page"),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED: one entry, cursor, when it is not"
                    + " 26 characters of 0-9 and A-Z; never the value"
                    + "; MALFORMED_REQUEST: the query cannot be read",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "FORBIDDEN: the caller holds none of SALE, SALE_LEADER,"
                    + " SALES_MANAGER, ADMIN, LISTING_REVIEWER; the same for every id",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: the listing does not exist, the id is"
                    + " malformed, or the caller may not read it: one answer for all three",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = "INTERNAL_ERROR",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ListingHistoryResponse history(@PathVariable("listingId") String listingId,
            @RequestParam(name = "cursor", required = false) @Pattern(regexp = "^[0-9A-Z]{26}$") String cursor) {
        return converter.toResponse(queries.history(listingId, cursor, viewers.current()));
    }
}
