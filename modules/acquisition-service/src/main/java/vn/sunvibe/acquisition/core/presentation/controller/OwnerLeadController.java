package vn.sunvibe.acquisition.core.presentation.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.acquisition.core.application.query.LeadListQuery;
import vn.sunvibe.acquisition.core.application.query.LeadNoteResult;
import vn.sunvibe.acquisition.core.application.query.LeadScope;
import vn.sunvibe.acquisition.core.application.usecase.OwnerLeadCommandUseCase;
import vn.sunvibe.acquisition.core.application.usecase.OwnerLeadQueryUseCase;
import vn.sunvibe.acquisition.core.domain.exception.InvalidLeadCommandException;
import vn.sunvibe.acquisition.core.domain.model.lead.LeadAccess;
import vn.sunvibe.acquisition.core.domain.model.lead.LeadViewer;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;
import vn.sunvibe.acquisition.core.domain.model.lead.RequestCode;
import vn.sunvibe.acquisition.core.presentation.resolver.LeadViewerResolver;
import vn.sunvibe.acquisition.core.presentation.converter.OwnerLeadRequestConverter;
import vn.sunvibe.acquisition.core.presentation.converter.OwnerLeadResponseConverter;
import vn.sunvibe.acquisition.core.presentation.dto.request.AddLeadNoteRequest;
import vn.sunvibe.acquisition.core.presentation.dto.request.AssignLeadRequest;
import vn.sunvibe.acquisition.core.presentation.dto.request.AssignLeadsRequest;
import vn.sunvibe.acquisition.core.presentation.dto.request.ChangeLeadIntentRequest;
import vn.sunvibe.acquisition.core.presentation.dto.request.ChangeLeadStatusRequest;
import vn.sunvibe.acquisition.core.presentation.dto.response.AssignLeadsResponse;
import vn.sunvibe.acquisition.core.presentation.dto.response.LeadActivityPageResponse;
import vn.sunvibe.acquisition.core.presentation.dto.response.LeadIntentChangePageResponse;
import vn.sunvibe.acquisition.core.presentation.dto.response.LeadNoteResponse;
import vn.sunvibe.acquisition.core.presentation.dto.response.LeadPageResponse;
import vn.sunvibe.acquisition.core.presentation.dto.response.OwnerLeadDetailResponse;
import vn.sunvibe.acquisition.core.presentation.dto.response.OwnerLeadSummaryResponse;
import vn.sunvibe.acquisition.core.presentation.validation.StorableText;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The staff owner-lead queue (acquisition-owner-lead-queue spec 5.5, 6). Only sale staff and ADMIN get in; a SALE
 * sees and works only the leads assigned to them, and a lead they may not see answers 404 exactly like a lead that
 * does not exist (acquisition-owner-lead-queue BR-2).
 */
@RestController
@RequestMapping(OwnerLeadController.PATH)
@Tag(name = "Owner leads (staff)")
@RequiredArgsConstructor
// acquisition-owner-lead-queue BR-1: sale staff and ADMIN only; SUPER_ADMIN passes hasRole('ADMIN') through the role
// hierarchy
@PreAuthorize("hasAnyRole('SALE','SALE_LEADER','SALES_MANAGER','ADMIN')")
public class OwnerLeadController {

    public static final String PATH = "/api/v1/staff/owner-leads";

    private final OwnerLeadQueryUseCase queryUseCase;
    private final OwnerLeadCommandUseCase commandUseCase;
    private final LeadViewerResolver viewerResolver;
    private final OwnerLeadRequestConverter requestConverter;
    private final OwnerLeadResponseConverter responseConverter;

    /**
     * GET /api/v1/staff/owner-leads
     * <p>
     * One page of the queue, overdue next actions first, then newest first. Listing is not recorded in the access log.
     */
    @GetMapping
    @Operation(summary = "List owner leads (SALE, SALE_LEADER, SALES_MANAGER, ADMIN, SUPER_ADMIN)",
            description = "scope=mine (default): leads assigned to the caller; unassigned: status NEW; all: every "
                    + "lead. A SALE may only use mine. First come the leads whose nextActionAt is now or earlier, the "
                    + "longest overdue first, then all others, newest first; ties by id, descending. Each request "
                    + "compares with its own time, so a lead can move to the front between two pages. The items "
                    + "hold no phone, email, address or coordinates.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "One page of leads",
                    content = @Content(schema = @Schema(implementation = LeadPageResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED on scope, status, wardCode, page or "
                    + "size; MALFORMED_REQUEST: the query cannot be read",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not sale staff or ADMIN, or a SALE asked "
                    + "for scope unassigned or all",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<LeadPageResponse> list(
            @Parameter(schema = @Schema(allowableValues = {"mine", "unassigned", "all"}, defaultValue = "mine"))
            @RequestParam(name = "scope", defaultValue = "mine")
            @Pattern(regexp = "mine|unassigned|all", message = "Scope must be mine, unassigned or all.")
            String scope,
            @Parameter(description = "Keep only these statuses (repeat the parameter); all when left out")
            @RequestParam(name = "status", required = false) List<OwnerLeadStatus> status,
            @Parameter(description = "Keep only leads of this ward", example = "20242",
                    schema = @Schema(maxLength = 10))
            @RequestParam(name = "wardCode", required = false)
            @Size(max = 10, message = "Ward code must be at most 10 characters.") @StorableText String wardCode,
            @Parameter(description = "Find one lead by its request code, SV-XXXX-XXXX. Case and outer spaces are "
                    + "ignored. Works with every scope and returns the lead only when the caller may see it in that "
                    + "scope; a code that is unknown and a code the caller may not see give the same empty page. A "
                    + "value that is not SV-XXXX-XXXX in the request-code alphabet gives 400 VALIDATION_FAILED on "
                    + "field requestCode. An empty value also gives 400, so clients omit the parameter",
                    example = "SV-AB2C-DE3F")
            @RequestParam(name = "requestCode", required = false) String requestCode,
            @Parameter(description = "Keep only the leads assigned to this user. Only with scope=all (SALE_LEADER, "
                    + "SALES_MANAGER, ADMIN); another scope gives 400. An id nobody holds gives an empty page. "
                    + "An empty value gives 400, so clients omit the parameter",
                    schema = @Schema(minLength = 1, maxLength = 26))
            @RequestParam(name = "assigneeUserId", required = false)
            @Size(min = 1, max = 26, message = "Assignee must be 1 to 26 characters.") @StorableText
            String assigneeUserId,
            @Parameter(description = "Zero-based page number")
            @RequestParam(name = "page", defaultValue = "0")
            @Min(value = 0, message = "Page must be 0 or more.") int page,
            @Parameter(description = "Leads per page, 1 to 100")
            @RequestParam(name = "size", defaultValue = "20")
            @Min(value = 1, message = "Size must be from 1 to 100.")
            @Max(value = 100, message = "Size must be from 1 to 100.") int size) {

        // Check order of this call (acquisition-owner-lead-queue-ui spec 4.3): the format of every parameter first
        // (400, the annotations above and the request code here), then the SALE scope rule (403), then the
        // assignee (400)
        // A malformed request code throws InvalidIntakeValueException (field requestCode): the intake value handler
        // of AcquisitionExceptionHandler answers the 400, not the lead command handler.
        String canonicalRequestCode = requestCode == null ? null
                : RequestCode.of(requestCode.strip().toUpperCase(Locale.ROOT)).getValue();
        LeadViewer viewer = viewer();
        LeadScope leadScope = LeadScope.valueOf(scope.toUpperCase(Locale.ROOT));
        // acquisition-owner-lead-queue US-2 AC-1: a SALE works only the leads assigned to them, so asking for the
        // unassigned leads or the whole queue is refused before anything is read
        if (viewer.access() == LeadAccess.OWN && leadScope != LeadScope.MINE) {
            throw new AccessDeniedException("A SALE may only list the leads assigned to them.");
        }
        // acquisition-owner-lead-queue-ui C-27: picking an assignee is a view of the whole queue, so any other scope
        // refuses it
        if (assigneeUserId != null && leadScope != LeadScope.ALL) {
            throw new InvalidLeadCommandException("assigneeUserId", "Assignee can only be used with scope all.");
        }
        // An empty status parameter converts to null: it filters nothing
        Set<OwnerLeadStatus> statuses = status == null ? Set.of()
                : status.stream().filter(Objects::nonNull).collect(Collectors.toSet());

        LeadListQuery query = new LeadListQuery(leadScope, statuses, wardCode, canonicalRequestCode, assigneeUserId,
                page, size);
        return ResponseEntity.ok(responseConverter.toPage(queryUseCase.list(viewer, query)));
    }

    /**
     * GET /api/v1/staff/owner-leads/{leadId}
     * <p>
     * The lead without its History, and one access-log row for the caller (acquisition-owner-lead-queue BR-7).
     */
    @GetMapping("/{leadId}")
    @Operation(summary = "Open an owner lead (SALE: own leads only; SALE_LEADER, SALES_MANAGER, ADMIN, SUPER_ADMIN)",
            description = "Contact data, consent and possible duplicates; the history is read in pages with "
                    + "getOwnerLeadHistory. Every call is recorded in the access log. A lead the caller may not see "
                    + "answers 404 like a lead that does not exist.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The lead",
                    content = @Content(schema = @Schema(implementation = OwnerLeadDetailResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not sale staff or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: no such lead, or the caller may not see it",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<OwnerLeadDetailResponse> get(@PathVariable("leadId") String leadId) {
        return ResponseEntity.ok(responseConverter.toDetail(queryUseCase.get(viewer(), leadId)));
    }

    /**
     * POST /api/v1/staff/owner-leads/{leadId}/assign
     * <p>
     * Give the lead to a SALE or SALE_LEADER; the previous holder loses access at once
     * (acquisition-owner-lead-queue US-3).
     */
    @PostMapping("/{leadId}/assign")
    @Operation(summary = "Assign an owner lead (SALE_LEADER, SALES_MANAGER, ADMIN, SUPER_ADMIN)",
            description = "The current assignee again changes nothing (200, same version).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The lead after the assignment",
                    content = @Content(schema = @Schema(implementation = OwnerLeadSummaryResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED on assigneeUserId, expectedVersion "
                    + "or note; MALFORMED_REQUEST",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not SALE_LEADER, SALES_MANAGER or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: no such lead",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION (field expectedVersion) or "
                    + "INVALID_STATE_TRANSITION (field status: the lead is closed)",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "422", description = "INELIGIBLE_ASSIGNEE (field assigneeUserId): unknown "
                    + "user, cannot sign in, or neither SALE nor SALE_LEADER",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    // acquisition-owner-lead-queue BR-1: only leaders, sales managers and ADMIN hand out leads
    @PreAuthorize("hasAnyRole('SALE_LEADER','SALES_MANAGER','ADMIN')")
    public ResponseEntity<OwnerLeadSummaryResponse> assign(@PathVariable("leadId") String leadId,
                                                           @Valid @RequestBody AssignLeadRequest request) {
        return ResponseEntity.ok(responseConverter.toSummary(
                commandUseCase.assign(viewer(), requestConverter.toCommand(leadId, request))));
    }

    /**
     * POST /api/v1/staff/owner-leads/assignments
     * <p>
     * Give several leads to one SALE or SALE_LEADER in one action, one outcome per lead
     * (acquisition-owner-lead-bulk-assign spec 4.1). A lead that is unknown or hidden is an outcome, not a 404.
     */
    @PostMapping("/assignments")
    @Operation(summary = "Assign several owner leads to one person (SALE_LEADER, SALES_MANAGER, ADMIN, SUPER_ADMIN)",
            description = "Each lead is assigned like POST .../{leadId}/assign, independently of the others; results "
                    + "come back in request order. The assignee is checked once for the whole request. Writes no "
                    + "access-log row.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "One outcome per lead of the request, in request order",
                    content = @Content(schema = @Schema(implementation = AssignLeadsResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED on assigneeUserId, note, leads (missing, "
                    + "empty, more than 20, a lead twice, not an array) or an item (leads[<i>], leads[<i>].leadId, "
                    + "leads[<i>].expectedVersion; a value of the wrong JSON type on leads.<i>.leadId or "
                    + "leads.<i>.expectedVersion); MALFORMED_REQUEST. No lead changed",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not SALE_LEADER, SALES_MANAGER or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION: the database refused the "
                    + "transaction; no lead changed. Clients read only the code",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "422", description = "INELIGIBLE_ASSIGNEE (field assigneeUserId): unknown "
                    + "user, deleted, cannot sign in, or neither SALE nor SALE_LEADER; checked once, also when every "
                    + "lead is already theirs. No lead changed",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = "INTERNAL_ERROR: no lead changed",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    // acquisition-owner-lead-bulk-assign BR-1: the roles that assign one lead, checked on every call
    @PreAuthorize("hasAnyRole('SALE_LEADER','SALES_MANAGER','ADMIN')")
    public ResponseEntity<AssignLeadsResponse> assignLeads(@Valid @RequestBody AssignLeadsRequest request) {
        return ResponseEntity.ok(responseConverter.toAssignLeads(
                commandUseCase.assignLeads(viewer(), requestConverter.toCommand(request))));
    }

    /**
     * POST /api/v1/staff/owner-leads/{leadId}/status-changes
     * <p>
     * Move the lead along the pipeline (acquisition module brief BR-3).
     */
    @PostMapping("/{leadId}/status-changes")
    @Operation(summary = "Change the status of an owner lead (SALE: own leads only; SALE_LEADER, SALES_MANAGER, "
            + "ADMIN, SUPER_ADMIN)",
            description = "Closing (DUPLICATE, REJECTED, WITHDRAWN) needs a reason; DUPLICATE also needs "
                    + "duplicateOfLeadId, a lead the caller can see. A lead that another lead names as its original "
                    + "cannot become DUPLICATE (409 INVALID_STATE_TRANSITION). completedNextActionAt ends the "
                    + "lead's next action when it is still at that time; closing ends it in any case.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The lead after the change",
                    content = @Content(schema = @Schema(implementation = OwnerLeadSummaryResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED on toStatus, expectedVersion, "
                    + "reason, duplicateOfLeadId, note, nextActionAt or completedNextActionAt (also when sent with "
                    + "nextActionAt, checked before the lead); MALFORMED_REQUEST",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not sale staff or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: no such lead, or the caller may not see it",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "INVALID_STATE_TRANSITION (field toStatus; "
                    + "allowedValues lists the statuses the lead's status may move to, except that DUPLICATE may be "
                    + "listed for a lead that other leads name as their original and is still refused: closing such "
                    + "a lead as DUPLICATE answers this code without DUPLICATE in allowedValues) or "
                    + "CONCURRENT_MODIFICATION (field expectedVersion)",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<OwnerLeadSummaryResponse> changeStatus(@PathVariable("leadId") String leadId,
                                                                 @Valid @RequestBody ChangeLeadStatusRequest request) {
        return ResponseEntity.ok(responseConverter.toSummary(
                commandUseCase.changeStatus(viewer(), requestConverter.toCommand(leadId, request))));
    }

    /**
     * POST /api/v1/staff/owner-leads/{leadId}/intent-changes
     * <p>
     * Record a new requirement agreed with the owner (survey-schedule US-5); the roles of a status change.
     */
    @PostMapping("/{leadId}/intent-changes")
    @Operation(summary = "Change the requirement (rental intent and price) of an owner lead (SALE: own leads only; "
            + "SALE_LEADER, SALES_MANAGER, ADMIN, SUPER_ADMIN)",
            description = "Allowed in ASSIGNED, CONTACTED, ON_HOLD and SURVEY_SCHEDULED, unless the cycle has a "
                    + "current PASSED checklist revision (one that was not requalified); ASSIGNED and "
                    + "SURVEY_SCHEDULED move to CONTACTED. Starts a new intent cycle and cancels the scheduled survey "
                    + "appointment, if any. askingPrice must be sent: a price or null.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The lead after the change",
                    content = @Content(schema = @Schema(implementation = OwnerLeadSummaryResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED on expectedVersion, newIntent (not "
                    + "a rental intent or the same as now), askingPrice (missing key), askingPrice.amount, "
                    + "askingPrice.currency, askingPrice.unit, reason, basis.confirmedOn (in the future or before "
                    + "the lead was created) or basis.text; MALFORMED_REQUEST",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not sale staff or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: no such lead, or the caller may not see it",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION (field expectedVersion) or "
                    + "INVALID_STATE_TRANSITION (field status, allowedValues the statuses that allow the change)",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<OwnerLeadSummaryResponse> changeIntent(@PathVariable("leadId") String leadId,
                                                                 @Valid @RequestBody ChangeLeadIntentRequest request) {
        return ResponseEntity.ok(responseConverter.toSummary(
                commandUseCase.changeIntent(viewer(), requestConverter.toCommand(leadId, request))));
    }

    /**
     * GET /api/v1/staff/owner-leads/{leadId}/intent-changes
     * <p>
     * The requirement changes older than those the caller has, in pages (survey-schedule BR-8). Every read is recorded
     * in the access log.
     */
    @GetMapping("/{leadId}/intent-changes")
    @Operation(operationId = "getOwnerLeadIntentChanges", summary = "Read the older requirement changes of an owner "
            + "lead (SALE: own leads only; SALE_LEADER, SALES_MANAGER, ADMIN, SUPER_ADMIN)",
            description = "20 changes a page, newest first; the 20 newest of all are in the detail of the lead. "
                    + "Changes recorded while the caller pages on do not move these. Every call is recorded in the "
                    + "access log. A lead the caller may not see answers 404 like a lead that does not exist.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "One page of older changes; empty when there is none",
                    content = @Content(schema = @Schema(implementation = LeadIntentChangePageResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED on beforeCycle; "
                    + "MALFORMED_REQUEST: the query cannot be read",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not sale staff or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: no such lead, or the caller may not see it",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<LeadIntentChangePageResponse> intentChanges(
            @PathVariable("leadId") String leadId,
            @Parameter(description = "Only changes whose newIntentCycle is smaller: the newIntentCycle of the oldest "
                    + "change the caller has")
            @RequestParam("beforeCycle")
            @Min(value = 1, message = "beforeCycle must be at least 1.") int beforeCycle) {
        return ResponseEntity.ok(responseConverter.toIntentChangePage(
                queryUseCase.intentChanges(viewer(), leadId, beforeCycle)));
    }

    /**
     * GET /api/v1/staff/owner-leads/{leadId}/activities
     * <p>
     * One page of the history, newest first, and one access-log row for the caller, as opening the lead does
     * (acquisition-owner-lead-queue BR-7).
     */
    @GetMapping("/{leadId}/activities")
    @Operation(operationId = "getOwnerLeadHistory", summary = "Read the history of an owner lead in pages (SALE: own "
            + "leads only; SALE_LEADER, SALES_MANAGER, ADMIN, SUPER_ADMIN)",
            description = "50 entries a page, newest first. Entries added while the caller pages on change neither the "
                    + "next pages nor their order. Every call is recorded in the access log. A lead the caller may not "
                    + "see answers 404 like a lead that does not exist.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "One page of the history; empty when the cursor is no "
                    + "entry of this lead",
                    content = @Content(schema = @Schema(implementation = LeadActivityPageResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED on cursor, checked before the lead"
                    + "; MALFORMED_REQUEST: the query cannot be read",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not sale staff or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: no such lead, or the caller may not see it",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<LeadActivityPageResponse> history(
            @PathVariable("leadId") String leadId,
            @Parameter(description = "The nextCursor of the page before; leave it out for the newest entries")
            @RequestParam(name = "cursor", required = false)
            @Pattern(regexp = "^[0-9]{1,19}$", message = "Cursor must be the nextCursor of a page.") String cursor) {
        return ResponseEntity.ok(responseConverter.toActivityPage(queryUseCase.history(viewer(), leadId, cursor)));
    }

    /**
     * POST /api/v1/staff/owner-leads/{leadId}/activities
     * <p>
     * Record a note, optionally with the next action time (acquisition-owner-lead-queue BR-8) or the one it ends
     * (acquisition-owner-lead-queue-ui DS-D4). With an Idempotency-Key,
     * a note sent again is answered with the first one (SV-245).
     */
    @PostMapping("/{leadId}/activities")
    @Operation(summary = "Add a note to an owner lead (SALE: own leads only; SALE_LEADER, SALES_MANAGER, ADMIN, "
            + "SUPER_ADMIN)",
            description = "A note with nextActionAt also updates the lead (new version), and so does one whose "
                    + "completedNextActionAt is still the lead's next action time, which it ends; otherwise the lead "
                    + "row is unchanged. A client that may send a note again sends an Idempotency-Key: the same key "
                    + "and body from the same user within 24 hours save nothing more and return the first entry, with "
                    + "the lead as it is now and the header Idempotent-Replayed: true. Without the key every call "
                    + "saves a note.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "The history entry (of a replay the first one) "
                    + "and the lead as it is now",
                    headers = @Header(name = OwnerIntakeController.REPLAYED_HEADER, description = "true when the entry "
                            + "of an earlier request is returned", schema = @Schema(type = "string",
                            allowableValues = "true")),
                    content = @Content(schema = @Schema(implementation = LeadNoteResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED on note, nextActionAt, "
                    + "completedNextActionAt (also when sent with nextActionAt, checked before the lead) or "
                    + "Idempotency-Key; MALFORMED_REQUEST",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not sale staff or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: no such lead, or the caller may not see it",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "INVALID_STATE_TRANSITION (field status): the lead is "
                    + "closed; CONCURRENT_MODIFICATION (no field): a note with nextActionAt lost to a change "
                    + "saved at the same time, or an earlier sending by the caller with the same key is still "
                    + "running: send it again with the same key, a new key could save the note twice; or "
                    + "IDEMPOTENCY_KEY_REUSED (no field): the caller used the key within "
                    + "24 hours for another lead, note, nextActionAt or completedNextActionAt",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored, send the same request again with the same key",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<LeadNoteResponse> addNote(@PathVariable("leadId") String leadId,
                                                    @Valid @RequestBody AddLeadNoteRequest request,
                                                    @Parameter(description = "Optional; 8 to 64 letters, digits, '-' "
                                                            + "or '_' (the client sends a UUID)")
                                                    @RequestHeader(name = OwnerIntakeController.IDEMPOTENCY_KEY_HEADER,
                                                            required = false) String idempotencyKey) {
        // Checked here and not by an annotation: one on this parameter would change how a bad body is answered
        if (idempotencyKey != null && !OwnerIntakeController.IDEMPOTENCY_KEY.matcher(idempotencyKey).matches()) {
            throw new InvalidLeadCommandException(OwnerIntakeController.IDEMPOTENCY_KEY_HEADER,
                    "Idempotency-Key must be 8 to 64 letters, digits, '-' or '_'.");
        }
        LeadNoteResult result = commandUseCase.addNote(viewer(),
                requestConverter.toCommand(leadId, request, idempotencyKey));

        ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.CREATED);
        if (result.replayed()) {
            response.header(OwnerIntakeController.REPLAYED_HEADER, "true");
        }
        return response.body(responseConverter.toNote(result));
    }

    private LeadViewer viewer() {
        return viewerResolver.current();
    }
}
