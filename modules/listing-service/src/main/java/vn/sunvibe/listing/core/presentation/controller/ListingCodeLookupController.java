package vn.sunvibe.listing.core.presentation.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.listing.core.application.usecase.ListingCodeLookupQueryUseCase;
import vn.sunvibe.listing.core.presentation.converter.ListingCodeLookupConverter;
import vn.sunvibe.listing.core.presentation.dto.response.ListingCodeLookupResponse;
import vn.sunvibe.listing.core.presentation.resolver.ListingViewerResolver;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

/**
 * The code lookup of the staff workspace (listing-detail US-12; E07-S15b spec 3.1, E07S15b-D1, D3, D10). The role gate
 * admits the five staff roles, as the listing read and the internal list do; the use case answers a listing only to a
 * caller who may read it (listing BR-5), so another Sale's listing answers as an unknown code. A missing, blank or
 * over-long text is refused by the built-in method validation before the gate, naming {@code code} and never its
 * value. Nothing here is public, and the lookup writes no log line and no row (E07S15b-D8).
 */
@RestController
@RequestMapping(ListingController.PATH)
@RequiredArgsConstructor
@Tag(name = "Listing")
public class ListingCodeLookupController {

    private final ListingCodeLookupQueryUseCase lookups;
    private final ListingViewerResolver viewers;
    private final ListingCodeLookupConverter converter;

    @GetMapping("/code-lookup")
    @PreAuthorize("hasAnyRole('SALE','SALE_LEADER','SALES_MANAGER','ADMIN','LISTING_REVIEWER')")
    @Operation(operationId = "getListingCodeLookup",
            summary = "Finds one listing of the caller's scope by the code a caller reads out or the public link they"
                    + " send; nothing of it is public",
            description = "The code is read in any case, with or without TD, dashes or spaces; a link is read by the"
                    + " code at the end of its last segment. A code no listing holds, a text that is no listing code"
                    + " and a listing outside the caller's scope give the same NO_MATCH answer; an owner request code"
                    + " (SV-) gives OWNER_REQUEST_CODE. A SALE finds only the listings of their own agreements.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The lookup ran: FOUND with the listing, NO_MATCH, or"
                    + " OWNER_REQUEST_CODE"),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED: code is missing, blank or longer than"
                    + " 300 characters; one entry naming code, never the value"
                    + "; MALFORMED_REQUEST: the query cannot be read",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "FORBIDDEN: the caller holds none of SALE, SALE_LEADER,"
                    + " SALES_MANAGER, ADMIN, LISTING_REVIEWER",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = "INTERNAL_ERROR",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ListingCodeLookupResponse lookup(
            @RequestParam(name = "code", required = false) @NotBlank @Size(max = 300) String code) {
        return converter.toResponse(lookups.lookup(code, viewers.current()));
    }
}
