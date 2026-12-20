package vn.sunvibe.listing.core.presentation.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.listing.core.application.usecase.ListingPublicListQuery;
import vn.sunvibe.listing.core.application.usecase.ListingPublicQueryUseCase;
import vn.sunvibe.listing.core.presentation.converter.ListingPublicResponseConverter;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPublicListResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPublicResponse;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

/**
 * The anonymous reads of listings (ADR-012 decisions 1, 4, 8): one listing by its public code (listing-publish E06-S7
 * spec section 4.1, E06S7-D5 to D8; listing-publish BR-14 without photos), and the list of shown listings
 * (listing-search E07-S13 spec E07S13-D5). No token is needed and a token changes nothing; both paths are listed by name
 * in the security chain's public GETs and each has its own rate rule. {@code ListingPublicReadFilter} sets
 * {@code Cache-Control: no-store} on every GET answer of both paths, answers the one 404 itself while the switch is off
 * or the code is not of the code's form, so this controller sees only well-formed codes, and answers 405 to HEAD on both
 * paths. The use case evaluates every display condition at the read and answers the same 404 for an unknown or a hidden
 * listing. Runs without open-in-view.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Public listing")
public class ListingPublicController {

    /** The public path of one listing; {@code ListingPublicReadFilter} matches on it as MVC and Security do. */
    public static final String PATH = "/api/v1/public/listings/{code}";

    /** The public path of the list (E07S13-D5); {@code ListingPublicReadFilter} matches on it as MVC and Security do. */
    public static final String LIST_PATH = "/api/v1/public/listings";

    private static final String NO_STORE = "no-store on every answer of the path";

    private final ListingPublicQueryUseCase queries;
    private final ListingPublicResponseConverter responses;

    @GetMapping(PATH)
    @Operation(operationId = "getPublicListing", summary = "The public data of a shown listing, by its public code")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The listing is shown now: its public data and the date"
                    + " of its latest valid confirmation",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ListingPublicResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: the public read is switched off, the code is"
                    + " not of the code's form, or no listing with that code is shown now: one answer for all",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "429", description = "RATE_LIMITED: too many reads from this address; the"
                    + " Retry-After header gives the seconds to wait",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = "INTERNAL_ERROR: a read failed, or a condition answered a"
                    + " value this server does not know; nothing is shown",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<ListingPublicResponse> publicListing(@PathVariable("code") String code) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(responses.toResponse(queries.publicListing(code)));
    }

    /**
     * One page of the shown listings (E07S13-D5 to D7). Only {@code page} is read; another query parameter is ignored. A
     * page that is not an integer from 1 to 50 is refused by the binding and its method validation, which
     * {@code ListingExceptionHandler} answers as 400 naming {@code page}, never the value. The two headers are read by
     * the rate filter only (E07S13-D12, D13), documented here and not bound.
     */
    @GetMapping(LIST_PATH)
    @Operation(operationId = "listPublicListings", summary = "One page of the shown listings, newest confirmation first",
            parameters = {
                    @Parameter(name = "X-Sunvibe-Service-Key", in = ParameterIn.HEADER, required = false,
                            description = "The web server's key for the list; a caller without it is limited per"
                                    + " address", schema = @Schema(type = "string")),
                    @Parameter(name = "X-Sunvibe-Visitor-Ip", in = ParameterIn.HEADER, required = false,
                            description = "The visitor's address as the web server saw it; read only beside a valid"
                                    + " key", schema = @Schema(type = "string"))
            })
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Up to 20 cards of shown listings, newest confirmation"
                    + " first, with the count of shown listings up to 1,000 and whether a next page exists",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ListingPublicListResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED: the page is not an integer from 1 to"
                    + " 50; one entry names page, never the value",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: the public list is switched off",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "429", description = "RATE_LIMITED: too many reads from this address or with"
                    + " this key; the Retry-After header gives the seconds to wait",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = "INTERNAL_ERROR: a read failed, a listing's facts could"
                    + " not be read, or a ward is not in the catalog's province; no list is shown",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<ListingPublicListResponse> publicListings(
            @RequestParam(name = "page", defaultValue = "1") @Min(1) @Max(50) int page) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(responses.toListResponse(queries.publicListings(ListingPublicListQuery.unfiltered(page))));
    }
}
