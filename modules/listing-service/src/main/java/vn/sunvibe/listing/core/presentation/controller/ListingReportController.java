package vn.sunvibe.listing.core.presentation.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.listing.core.application.usecase.ListingReportCommandUseCase;
import vn.sunvibe.listing.core.presentation.converter.ListingReportRequestConverter;
import vn.sunvibe.listing.core.presentation.dto.response.ListingReportResponse;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

/**
 * The anonymous report of a listing (listing-detail US-8, BR-11; E07-S2 spec 4.1, E07S2-D12; ADR-012 decision 4), now
 * answered as switched off in every environment (E07-S3 spec E07S3-D1, owner 2026-12-10). No token is needed and a token
 * changes nothing; the path is listed by name in the security chain's public POSTs and keeps its own rate rule.
 * {@code ListingReportFilter} sets {@code Cache-Control: no-store} before this controller. The route reads no request:
 * every request answers the same 202 with the company channel, whatever its code or content, and nothing is stored, so
 * nothing tells a caller whether a listing exists. The mapping declares no {@code consumes} and takes no body, so no
 * message converter refuses one. Runs without open-in-view.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Public listing")
public class ListingReportController {

    /** The public path of a report; {@code ListingReportFilter} matches on it as MVC and Security do. */
    public static final String PATH = "/api/v1/public/listing-reports";

    private static final String NO_STORE = "no-store on every answer of the path";

    private final ListingReportCommandUseCase reports;
    private final ListingReportRequestConverter converter;

    /**
     * Reads nothing of the request, not its body, its headers or its address (listing-detail E07-S3 spec E07S3-D1), so
     * every request gets the same answer.
     */
    @PostMapping(PATH)
    @Operation(operationId = "submitListingReport", summary = "Report a listing without an account")
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "Taken; nothing is promised and no report is named. The"
                    + " same answer to every request, whatever its body: nothing is read or stored",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ListingReportResponse.class))),
            @ApiResponse(responseCode = "429", description = "RATE_LIMITED: too many reports from this address; the"
                    + " Retry-After header gives the seconds to wait",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = "INTERNAL_ERROR: the report could not be handled",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<ListingReportResponse> submit() {
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(converter.toResponse(reports.switchedOffAnswer()));
    }
}
