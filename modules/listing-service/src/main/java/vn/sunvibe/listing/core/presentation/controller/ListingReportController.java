package vn.sunvibe.listing.core.presentation.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.listing.core.application.usecase.ListingReportCommandUseCase;
import vn.sunvibe.listing.core.presentation.converter.ListingReportRequestConverter;
import vn.sunvibe.listing.core.presentation.dto.request.ListingReportRequest;
import vn.sunvibe.listing.core.presentation.dto.response.ListingReportResponse;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

/**
 * The anonymous report of a listing (listing-detail US-8, BR-11; E07-S2 spec 4.1, E07S2-D12; ADR-012 decision 4). No
 * token is needed and a token changes nothing; the path is listed by name in the security chain's public POSTs and has
 * its own rate rule. {@code ListingReportFilter} sets {@code Cache-Control: no-store} and answers 413 for a body above
 * 16 KB or of unknown length before this controller. Every valid request answers the same 202, whether the report was
 * stored, absorbed as a repeat, dropped for an unknown code or switched off: nothing tells a caller whether a listing
 * exists. The mapping declares no {@code consumes}, as the module's other POSTs. Runs without open-in-view.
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
     * Reads the caller's address from {@code getRemoteAddr()} only (E07S2-D4; security.md) and its {@code User-Agent},
     * which a browser sends by itself and a page cannot set, so the header is read but not part of the contract.
     */
    @PostMapping(PATH)
    @Operation(operationId = "submitListingReport", summary = "Report a listing without an account")
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "Taken; nothing is promised and no report is named. The"
                    + " same answer whether the report was stored, absorbed as a repeat or dropped",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ListingReportResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED: a field breaks its rule, one entry"
                    + " naming it, never the value; or MALFORMED_REQUEST: the body cannot be read (unreadable JSON, an"
                    + " unknown category, a wrong JSON type), no entry",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "413", description = "PAYLOAD_TOO_LARGE: the body is larger than 16 KB, or its"
                    + " length is not announced",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "429", description = "RATE_LIMITED: too many reports from this address; the"
                    + " Retry-After header gives the seconds to wait",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = "INTERNAL_ERROR: the report could not be handled",
                    headers = @Header(name = "Cache-Control", description = NO_STORE,
                            schema = @Schema(type = "string")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<ListingReportResponse> submit(
            @Valid @RequestBody ListingReportRequest request, HttpServletRequest http,
            @Parameter(hidden = true) @RequestHeader(value = "User-Agent", required = false) String userAgent) {
        ListingReportResponse answer = converter.toResponse(
                reports.submit(converter.toCommand(request, http.getRemoteAddr(), userAgent)));
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).body(answer);
    }
}
