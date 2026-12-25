package vn.sunvibe.listing.core.presentation.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.listing.core.application.usecase.ListingListQueryUseCase;
import vn.sunvibe.listing.core.domain.model.listing.DisplayReason;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.presentation.converter.ListingListConverter;
import vn.sunvibe.listing.core.presentation.dto.response.ListingListResponse;
import vn.sunvibe.listing.core.presentation.resolver.ListingViewerResolver;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

import java.time.LocalDate;

/**
 * The internal listing list of the staff workspace (listing-publish US-10; E06-S16a spec 4.1). The role gate admits
 * the five staff roles; the use case reads a SALE's own listings only, as the listing read does (listing BR-5,
 * listing-publish E06S16a-D1), and checks a limited caller's cursor before it reads (listing-publish E06S16a-D4). The
 * dates are ISO only: without {@code @DateTimeFormat} Spring would read the request locale's short style
 * (listing-publish E06S16a-P10). Nothing here is public and the read writes no log line (listing-publish E06S16a-D10).
 */
@RestController
@RequestMapping(ListingController.PATH)
@RequiredArgsConstructor
@Tag(name = "Listing")
public class ListingListController {

    private final ListingListQueryUseCase queries;
    private final ListingViewerResolver viewers;
    private final ListingListConverter converter;

    @GetMapping
    @PreAuthorize("hasAnyRole('SALE','SALE_LEADER','SALES_MANAGER','ADMIN','LISTING_REVIEWER')")
    @Operation(operationId = "getListings",
            summary = "The listings the caller may read, newest first, 50 a page, with their display conditions",
            description = "One answer reads at most the 1,000 newest listings that pass the filters applied in SQL."
                    + " Those window-narrowing filters are: state other than ARCHIVED, visible=true, reason other than"
                    + " LISTING_STATE, reconfirmationDue=true, and takedownMarked (true or false). The other filters"
                    + " (state=ARCHIVED, visible=false, reason=LISTING_STATE, reconfirmationDue=false, agreementEndFrom,"
                    + " agreementEndTo) read the agreement's data and are applied only to the rows read. hasMore with"
                    + " no nextCursor: none of a SALE's own listings lies among the listings read; narrow with one of"
                    + " the window-narrowing filters. A SALE reads only the listings of their own agreements.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "At most 50 listings, newest first, and the position"
                    + " to load more from"),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED: one entry naming the parameter whose"
                    + " value is unreadable, never the value; also for a cursor that names no listing of a SALE's own"
                    + " (read the first answer again)"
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
    public ListingListResponse listings(
            @RequestParam(name = "state", required = false) ListingState state,
            @RequestParam(name = "visible", required = false) Boolean visible,
            @RequestParam(name = "reason", required = false) DisplayReason reason,
            @RequestParam(name = "reconfirmationDue", required = false) Boolean reconfirmationDue,
            @RequestParam(name = "takedownMarked", required = false) Boolean takedownMarked,
            @RequestParam(name = "agreementEndFrom", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate agreementEndFrom,
            @RequestParam(name = "agreementEndTo", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate agreementEndTo,
            @RequestParam(name = "cursor", required = false) @Pattern(regexp = "^[0-9A-Z]{26}$") String cursor) {
        return converter.toResponse(queries.listings(converter.toQuery(state, visible, reason, reconfirmationDue,
                takedownMarked, agreementEndFrom, agreementEndTo, cursor), viewers.current()));
    }
}
