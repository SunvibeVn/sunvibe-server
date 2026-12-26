package vn.sunvibe.listing.core.presentation.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.listing.core.application.usecase.ListingStopCommandUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingStopQueryUseCase;
import vn.sunvibe.listing.core.presentation.converter.ListingStopConverter;
import vn.sunvibe.listing.core.presentation.dto.request.ListingArchiveRequest;
import vn.sunvibe.listing.core.presentation.dto.request.ListingPauseRequest;
import vn.sunvibe.listing.core.presentation.dto.request.ListingReinstatementRequest;
import vn.sunvibe.listing.core.presentation.dto.request.ListingResumptionRequest;
import vn.sunvibe.listing.core.presentation.dto.request.ListingTakedownRequest;
import vn.sunvibe.listing.core.presentation.dto.response.ListingArchiveResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingStateChangeResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingStopsResponse;
import vn.sunvibe.listing.core.presentation.resolver.ListingViewerResolver;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

/**
 * The stops of a listing (listing-publish US-8 AC-1 to AC-5, BR-12; E06-S8 spec section 4, E06S8-D2, D5, D10, D16):
 * pause, resume, urgent unpublish, reinstatement and the controls read; and its archive (US-9; E06-S9 spec sections 4.1,
 * 4.2): the archive command and the archive read. Each operation carries its role gate, which
 * answers 403 for every id after the body's shape (E06S8-D5 steps 1 and 2); the scope, the independence and the state
 * are checked in the use cases, and the actor is the principal, never a body field. Every path runs without open-in-view
 * (ADR-012 decision 8). Nothing here is public.
 */
@RestController
@RequestMapping(ListingController.PATH)
@RequiredArgsConstructor
@Tag(name = "Listing")
public class ListingStopController {

    private static final String BAD_BODY_WITH_NOTE = "VALIDATION_FAILED (one entry per field: dataVersion missing or"
            + " negative, reasonGroup missing or outside its list, note missing, blank or breaking its rule) or"
            + " MALFORMED_REQUEST (the body cannot be read); answered before the role";
    private static final String BAD_VERSION = "VALIDATION_FAILED (one entry per field: dataVersion missing or"
            + " negative) or MALFORMED_REQUEST (the body cannot be read); answered before the role";
    private static final String BAD_NOTE = "VALIDATION_FAILED (one entry per field: dataVersion missing or negative,"
            + " note missing, blank or breaking its rule) or MALFORMED_REQUEST (the body cannot be read); answered"
            + " before the role";
    private static final String BAD_ARCHIVE = "VALIDATION_FAILED (one entry per field: dataVersion missing or"
            + " negative, reasonGroup missing or outside the four a person gives, note breaking its rule) or"
            + " MALFORMED_REQUEST (the body cannot be read); answered before the role";
    private static final String NOT_FOUND = "NOT_FOUND: the listing does not exist, the id is malformed, or the caller"
            + " is outside the command's scope: one answer for all";
    private static final String REFUSED = "LISTING_ARCHIVED, CONCURRENT_MODIFICATION (the data version is stale, or"
            + " another command moved it between the command's reads) or LISTING_STATE_CONFLICT (the command does not"
            + " apply to the listing's state); nothing is written";
    private static final String SERVER_ERROR = "INTERNAL_ERROR; nothing is written";
    private static final String TRY_SERVER_ERROR = "INTERNAL_ERROR (also for an E05 group or an availability code"
            + " this server does not know, read for the try of the waiting Approved revision); nothing is written";

    private final ListingStopCommandUseCase commands;
    private final ListingStopQueryUseCase queries;
    private final ListingViewerResolver viewers;
    private final ListingStopConverter converter;

    /** listing-publish US-8 AC-1: the assigned Sale or a manager pauses a Published listing (E06S8-D2). */
    @PostMapping("/{listingId}/pause")
    @PreAuthorize("hasAnyRole('SALE','SALE_LEADER','SALES_MANAGER','ADMIN')")
    @Operation(operationId = "pauseListing", summary = "Pause a Published listing with a reason group and a note")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Paused: state PAUSED and the listing's new data version;"
                    + " the listing leaves the public read at once"),
            @ApiResponse(responseCode = "400", description = BAD_BODY_WITH_NOTE,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "FORBIDDEN: the caller holds none of SALE, SALE_LEADER,"
                    + " SALES_MANAGER, ADMIN; the same for every id",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = NOT_FOUND,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = REFUSED,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = SERVER_ERROR,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = ListingController.CHANGE_IN_PROGRESS,
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ListingStateChangeResponse pause(@PathVariable("listingId") String listingId,
                                            @Valid @RequestBody ListingPauseRequest request) {
        return converter.toResponse(commands.pause(converter.toPauseCommand(listingId, request), viewers.current()));
    }

    /** listing-publish US-8 AC-2: the assigned Sale or a manager resumes a Paused listing, no review (E06S8-D2). */
    @PostMapping("/{listingId}/resumption")
    @PreAuthorize("hasAnyRole('SALE','SALE_LEADER','SALES_MANAGER','ADMIN')")
    @Operation(operationId = "resumeListing", summary = "Resume a Paused listing; the waiting Approved revision is"
            + " tried")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Resumed: state PUBLISHED, the listing's new data version"
                    + " and the revision the try put live, or null; shown again at the first read where every display"
                    + " condition holds"),
            @ApiResponse(responseCode = "400", description = BAD_VERSION,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "FORBIDDEN: the caller holds none of SALE, SALE_LEADER,"
                    + " SALES_MANAGER, ADMIN; the same for every id",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = NOT_FOUND,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = REFUSED,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = TRY_SERVER_ERROR,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = ListingController.CHANGE_IN_PROGRESS,
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ListingStateChangeResponse resume(@PathVariable("listingId") String listingId,
                                             @Valid @RequestBody ListingResumptionRequest request) {
        return converter.toResponse(commands.resume(converter.toResumeCommand(listingId, request), viewers.current()));
    }

    /**
     * listing-publish US-8 AC-3: the assigned Sale, a manager or a listing reviewer urgently unpublishes an Unpublished,
     * Published or Paused listing (E06S8-D2).
     */
    @PostMapping("/{listingId}/takedown")
    @PreAuthorize("hasAnyRole('SALE','SALE_LEADER','SALES_MANAGER','ADMIN','LISTING_REVIEWER')")
    @Operation(operationId = "takeDownListing", summary = "Urgently unpublish a listing with a safety reason group and"
            + " a note")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Urgently unpublished: state URGENTLY_UNPUBLISHED and the"
                    + " listing's new data version; the listing leaves the public read at once"),
            @ApiResponse(responseCode = "400", description = BAD_BODY_WITH_NOTE,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "FORBIDDEN: the caller holds none of SALE, SALE_LEADER,"
                    + " SALES_MANAGER, ADMIN, LISTING_REVIEWER; the same for every id",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = NOT_FOUND,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = REFUSED,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = SERVER_ERROR,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = ListingController.CHANGE_IN_PROGRESS,
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ListingStateChangeResponse takeDown(@PathVariable("listingId") String listingId,
                                               @Valid @RequestBody ListingTakedownRequest request) {
        return converter.toResponse(commands.takeDown(converter.toTakedownCommand(listingId, request),
                viewers.current()));
    }

    /**
     * listing-publish US-8 AC-4, E-14: an independent listing reviewer reinstates an urgently unpublished listing to the
     * state it left (E06S8-D2, D12).
     */
    @PostMapping("/{listingId}/reinstatement")
    @PreAuthorize("hasAnyRole('LISTING_REVIEWER','ADMIN')")
    @Operation(operationId = "reinstateListing", summary = "Reinstate an urgently unpublished listing to the state it"
            + " left, with a note")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Reinstated: state UNPUBLISHED, PUBLISHED or PAUSED (a"
                    + " return to Unpublished whose try put a revision live answers PUBLISHED), the listing's new data"
                    + " version and the revision the try put live, or null"),
            @ApiResponse(responseCode = "400", description = BAD_NOTE,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "FORBIDDEN: the caller holds neither LISTING_REVIEWER nor"
                    + " ADMIN, the same for every id; or REVIEWER_NOT_INDEPENDENT with one entry per reason, in the"
                    + " order reasons.AUTHOR (an author of the live revision), reasons.ASSIGNED_SALE (the agreement's"
                    + " assigned Sale, whatever roles); nothing is written",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = NOT_FOUND,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = REFUSED,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = TRY_SERVER_ERROR,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = ListingController.CHANGE_IN_PROGRESS,
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ListingStateChangeResponse reinstate(@PathVariable("listingId") String listingId,
                                                @Valid @RequestBody ListingReinstatementRequest request) {
        return converter.toResponse(commands.reinstate(converter.toReinstateCommand(listingId, request),
                viewers.current()));
    }

    /**
     * listing-publish US-9 AC-2, listing BR-16 (E06-S9 spec section 4.1, E06S9-D2, D3): the assigned Sale or a manager
     * archives an unarchived listing with a reason group and an optional note; the reviewer does not.
     */
    @PostMapping("/{listingId}/archive")
    @PreAuthorize("hasAnyRole('SALE','SALE_LEADER','SALES_MANAGER','ADMIN')")
    @Operation(operationId = "archiveListing", summary = "Archive a listing with a reason group and an optional note")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Archived: state ARCHIVED and the listing's new data"
                    + " version; its Draft, Pending review and Approved revisions are cancelled, a Live one keeps its"
                    + " status, an open urgent unpublish stays open, and the listing leaves the public read at once"),
            @ApiResponse(responseCode = "400", description = BAD_ARCHIVE,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "FORBIDDEN: the caller holds none of SALE, SALE_LEADER,"
                    + " SALES_MANAGER, ADMIN; the same for every id",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = NOT_FOUND,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "LISTING_ARCHIVED (stored, or read as archived because"
                    + " its agreement ended) or CONCURRENT_MODIFICATION (the data version is stale, or another command"
                    + " moved it between the command's reads); nothing is written",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = SERVER_ERROR,
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = ListingController.CHANGE_IN_PROGRESS,
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ListingStateChangeResponse archive(@PathVariable("listingId") String listingId,
                                              @Valid @RequestBody ListingArchiveRequest request) {
        return converter.toResponse(commands.archive(converter.toArchiveCommand(listingId, request), viewers.current()));
    }

    /**
     * listing-publish US-9 AC-2, AC-3, listing BR-5 (E06-S9 spec section 4.2, E06S9-D12): the listing read's gate and
     * scope, since the answer carries the archive's private note.
     */
    @GetMapping("/{listingId}/archive")
    @PreAuthorize("hasAnyRole('SALE','SALE_LEADER','SALES_MANAGER','ADMIN','LISTING_REVIEWER')")
    @Operation(operationId = "getListingArchive", summary = "Whether and why a listing is archived")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The archive: its reason group, private note, the time it"
                    + " was stored, whether the system archived it and the state it left, each null when not known;"
                    + " a hint whether the caller may archive an unarchived listing"),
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
    public ListingArchiveResponse archiveRead(@PathVariable("listingId") String listingId) {
        return converter.toResponse(queries.archive(listingId, viewers.current()));
    }

    /** listing-publish US-8, BR-17 (E06S8-D10): the listing read's gate and scope; hints, the commands decide. */
    @GetMapping("/{listingId}/stops")
    @PreAuthorize("hasAnyRole('SALE','SALE_LEADER','SALES_MANAGER','ADMIN','LISTING_REVIEWER')")
    @Operation(operationId = "getListingStops", summary = "What stops a listing (its open pause and urgent unpublish)"
            + " and what the caller may do about it")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The stops; a listing read as archived has no record, no"
                    + " revision number and permits nothing"),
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
    public ListingStopsResponse stops(@PathVariable("listingId") String listingId) {
        return converter.toResponse(queries.stops(listingId, viewers.current()));
    }
}
