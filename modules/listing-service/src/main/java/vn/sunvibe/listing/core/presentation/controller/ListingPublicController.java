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
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.propertyeditors.CustomCollectionEditor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.listing.core.application.usecase.ListingPublicListQuery;
import vn.sunvibe.listing.core.application.usecase.ListingPublicQueryUseCase;
import vn.sunvibe.listing.core.domain.model.listing.PublicListOrder;
import vn.sunvibe.listing.core.presentation.converter.ListingPublicResponseConverter;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPublicListResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingPublicResponse;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

import java.util.List;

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

    /** listing-search E07-S8 spec 4.1 (E07S8-D7): a province or ward code of the catalog, 1 to 10 letters or digits. */
    private static final String PLACE_CODE = "^[0-9A-Za-z]{1,10}$";

    /** E07S8-D7: the most wards one list read takes. */
    private static final int MAX_WARDS = 10;

    /** listing-search E07-S9 spec 4.1 (E07S9-D1): the largest rent a money column holds, NUMERIC(15,0) of ADR-006. */
    private static final long MAX_RENT = 999_999_999_999_999L;

    private final ListingPublicQueryUseCase queries;
    private final ListingPublicResponseConverter responses;

    /**
     * listing-detail E07-S4 spec E07S4-D9: the key header is read by the rate filter only, documented here and not bound.
     */
    @GetMapping(PATH)
    @Operation(operationId = "getPublicListing", summary = "The public data of a shown listing, by its public code",
            parameters = @Parameter(name = "X-Sunvibe-Service-Key", in = ParameterIn.HEADER, required = false,
                    description = "The web server's key for the read of one listing; a caller without it is limited per"
                            + " address", schema = @Schema(type = "string")))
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
            @ApiResponse(responseCode = "429", description = "RATE_LIMITED: too many reads from this address or with"
                    + " this key; the Retry-After header gives the seconds to wait",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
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
     * One page of the shown listings (E07S13-D5 to D7), filtered by place and monthly rent and in one of three orders
     * (listing-search E07-S8 spec 4.1, E07S8-D7; E07-S9 spec 4.1, E07S9-D1): {@code page}, {@code province}, {@code ward}
     * (repeated, at most 10), {@code rentFrom}, {@code rentTo} and {@code sort} are read; another query parameter is
     * ignored. A value outside its rule (a page that is not an integer from 1 to 50, a code outside its pattern, an empty
     * one included, a repeated province, more than 10 wards, a rent that is not an integer from 0 to
     * 999,999,999,999,999, a sort outside the enum) is refused by the binding and its method validation, which
     * {@code ListingExceptionHandler} answers as 400 naming the parameter, never the value. An empty page or rent reads as
     * not given, and of a repeated one the first value counts. The two headers are read by the rate filter only
     * (E07S13-D12, D13), documented here and not bound.
     */
    @GetMapping(LIST_PATH)
    @Operation(operationId = "listPublicListings",
            summary = "One page of the shown listings, filtered by place and rent, in one of three orders",
            parameters = {
                    @Parameter(name = "X-Sunvibe-Service-Key", in = ParameterIn.HEADER, required = false,
                            description = "The web server's key for the list; a caller without it is limited per"
                                    + " address", schema = @Schema(type = "string")),
                    @Parameter(name = "X-Sunvibe-Visitor-Ip", in = ParameterIn.HEADER, required = false,
                            description = "The visitor's address as the web server saw it; read only beside a valid"
                                    + " key", schema = @Schema(type = "string"))
            })
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Up to 20 cards of the shown listings in the province and"
                    + " the wards asked and with a published monthly rent from rentFrom to rentTo, each when given, in"
                    + " the order asked (the latest confirmation first by default, or the monthly rent ascending or"
                    + " descending), with the count of those shown listings up to 1,000 and whether a next page exists;"
                    + " rentFrom above rentTo matches nothing: count 0",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ListingPublicListResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED: the page is not an integer from 1 to"
                    + " 50, a province or ward is not 1 to 10 letters or digits (an empty one included), the province"
                    + " is repeated, more than 10 wards are given, rentFrom or rentTo is not an integer from 0 to"
                    + " 999999999999999, or the sort is not LATEST_CONFIRMED, RENT_ASC or RENT_DESC; one entry names"
                    + " the parameter (page, province, ward, rentFrom, rentTo or sort), never the value"
                    + "; MALFORMED_REQUEST: the query cannot be read",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: the public list is switched off",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "429", description = "RATE_LIMITED: too many reads from this address or with"
                    + " this key; the Retry-After header gives the seconds to wait",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = "INTERNAL_ERROR: a read failed, a listing's facts could"
                    + " not be read, or a ward is not in the catalog's province; no list is shown",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<ListingPublicListResponse> publicListings(
            @RequestParam(name = "page", defaultValue = "1") @Min(1) @Max(50) int page,
            @Parameter(description = "Only the listings published in the province of this catalog code")
            @RequestParam(name = "province", required = false) @Pattern(regexp = PLACE_CODE) String province,
            @Parameter(description = "Only the listings published in one of these catalog ward codes, sent as"
                    + " ward=a&ward=b; a code given twice counts once")
            @RequestParam(name = "ward", required = false) @Size(max = MAX_WARDS)
            List<@Pattern(regexp = PLACE_CODE) String> ward,
            @Parameter(description = "Only the listings whose published monthly rent, in VND and without a fee or the"
                    + " deposit, is at least this")
            @RequestParam(name = "rentFrom", required = false) @Min(0) @Max(MAX_RENT) Long rentFrom,
            @Parameter(description = "Only the listings whose published monthly rent, in VND and without a fee or the"
                    + " deposit, is at most this")
            @RequestParam(name = "rentTo", required = false) @Min(0) @Max(MAX_RENT) Long rentTo,
            @Parameter(description = "LATEST_CONFIRMED: the latest confirmation first, then the latest put live;"
                    + " RENT_ASC and RENT_DESC: the monthly rent ascending or descending, then as LATEST_CONFIRMED")
            @RequestParam(name = "sort", defaultValue = "LATEST_CONFIRMED") PublicListOrder sort) {
        ListingPublicListQuery query = new ListingPublicListQuery(page, province, ward == null ? List.of() : ward,
                rentFrom, rentTo, sort);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(responses.toListResponse(queries.publicListings(query)));
    }

    /**
     * listing-search E07-S8 plan E07S8-P7: a list parameter binds each value as sent, so {@code ward=a,b} stays one value,
     * which its pattern refuses, instead of being split at the comma by the default conversion.
     */
    @InitBinder
    public void bindListsAsSent(WebDataBinder binder) {
        binder.registerCustomEditor(List.class, new CustomCollectionEditor(List.class));
    }
}
