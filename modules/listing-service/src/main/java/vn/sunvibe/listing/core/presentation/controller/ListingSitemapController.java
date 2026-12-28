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
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.listing.core.application.usecase.ListingSitemapQueryUseCase;
import vn.sunvibe.listing.core.presentation.converter.ListingSitemapResponseConverter;
import vn.sunvibe.listing.core.presentation.dto.response.ListingSitemapEntriesResponse;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

/**
 * The anonymous sitemap feed (listing-detail E07-S4 spec 4.1, E07S4-D8, D9; ADR-012 decisions 1, 4, 8): the shown listings
 * by code, for the web app's sitemap. No token is needed and a token changes nothing; the path is listed by name in the
 * security chain's public GETs and has its own rate rule. {@code ListingPublicReadFilter} sets
 * {@code Cache-Control: no-store} on every GET answer, answers 404 while the public read is switched off, and answers 405
 * to HEAD. {@code after} is one listing code or absent; an empty, a malformed or a repeated one is refused by its pattern
 * and answered as 400 naming the parameter, never the value. The key header is read by the rate filter only, documented
 * here and not bound. Runs without open-in-view, by the pattern of the one-listing read.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Public listing")
public class ListingSitemapController {

    /** The feed's path; {@code ListingPublicReadFilter} matches on it as MVC and Security do. */
    public static final String PATH = "/api/v1/public/listings/sitemap-entries";

    /** The form of {@code ListingCode}, written here since the contract shows it. */
    private static final String CODE = "^TD-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}$";

    private static final String NO_STORE = "no-store on every answer of the path";

    private final ListingSitemapQueryUseCase queries;
    private final ListingSitemapResponseConverter responses;

    @GetMapping(PATH)
    @Operation(operationId = "listPublicListingSitemapEntries",
            summary = "The shown listings by code, for the sitemap: their addresses' parts and when they last changed",
            parameters = @Parameter(name = "X-Sunvibe-Service-Key", in = ParameterIn.HEADER, required = false,
                    description = "The web server's key for the feed; a caller without it is limited per address",
                    schema = @Schema(type = "string")))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Up to 250 shown listings after the code given, by code, and"
                    + " the code to ask on with while more follow",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ListingSitemapEntriesResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED: after is not one listing code (an empty"
                    + " one included); one entry names the parameter, never the value"
                    + "; MALFORMED_REQUEST: the query cannot be read",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: the public read is switched off",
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
    public ResponseEntity<ListingSitemapEntriesResponse> sitemapEntries(
            @Parameter(description = "Only the listings after this code, which need not be that of a listing")
            @RequestParam(name = "after", required = false) @Pattern(regexp = CODE) String after) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(responses.toResponse(queries.sitemapEntries(after)));
    }
}
