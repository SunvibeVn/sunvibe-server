package vn.sunvibe.survey.core.presentation.controller.appointment;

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
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.survey.core.application.query.appointment.SurveyListQuery;
import vn.sunvibe.survey.core.application.query.appointment.SurveyListScope;
import vn.sunvibe.survey.core.application.usecase.appointment.SurveyAppointmentCommandUseCase;
import vn.sunvibe.survey.core.application.usecase.checklist.SurveyChecklistCommandUseCase;
import vn.sunvibe.survey.core.application.usecase.appointment.SurveyQueryUseCase;
import vn.sunvibe.survey.core.presentation.converter.ChecklistRequestConverter;
import vn.sunvibe.survey.core.presentation.converter.ChecklistResponseConverter;
import vn.sunvibe.survey.core.presentation.converter.SurveyRequestConverter;
import vn.sunvibe.survey.core.presentation.converter.SurveyResponseConverter;
import vn.sunvibe.survey.core.presentation.resolver.SurveyViewerResolver;
import vn.sunvibe.survey.core.presentation.dto.request.appointment.CancelAppointmentRequest;
import vn.sunvibe.survey.core.presentation.dto.request.appointment.ChangeAppointmentRequest;
import vn.sunvibe.survey.core.presentation.dto.request.appointment.ConfirmationRequest;
import vn.sunvibe.survey.core.presentation.dto.request.appointment.RecordVisitRequest;
import vn.sunvibe.survey.core.presentation.dto.request.checklist.ChecklistStartRequest;
import vn.sunvibe.survey.core.presentation.dto.response.appointment.SurveyCommandResponse;
import vn.sunvibe.survey.core.presentation.dto.response.appointment.SurveyPageResponse;
import vn.sunvibe.survey.core.presentation.dto.response.checklist.ChecklistStartedResponse;

import java.util.Locale;
import java.util.Optional;

/**
 * The survey appointments of staff (survey-schedule spec 7.1): the survey list, the commands on one appointment and
 * the start of a survey checklist on a visit (survey-checklist spec 7.1).
 * Sale staff and ADMIN only; a SALE sees and works only the appointments of the leads assigned to them, and an
 * appointment of a lead they may not see answers 404 exactly like one that does not exist (survey-schedule BR-1).
 */
@RestController
@RequestMapping(SurveyAppointmentController.PATH)
@Tag(name = "Surveys (staff)")
@RequiredArgsConstructor
// survey-schedule BR-1: sale staff and ADMIN only; SUPER_ADMIN passes hasRole('ADMIN') through the role hierarchy
@PreAuthorize("hasAnyRole('SALE','SALE_LEADER','SALES_MANAGER','ADMIN')")
public class SurveyAppointmentController {

    public static final String PATH = "/api/v1/staff/survey-appointments";

    private final SurveyQueryUseCase queryUseCase;
    private final SurveyAppointmentCommandUseCase commandUseCase;
    private final SurveyViewerResolver viewerResolver;
    private final SurveyRequestConverter requestConverter;
    private final SurveyResponseConverter responseConverter;
    private final SurveyChecklistCommandUseCase checklistCommandUseCase;
    private final ChecklistRequestConverter checklistRequestConverter;
    private final ChecklistResponseConverter checklistResponseConverter;

    /**
     * GET /api/v1/staff/survey-appointments
     * <p>
     * One page of scheduled appointments in the groups OVERDUE, TODAY, UPCOMING (survey-schedule spec A-11); not
     * access-logged.
     */
    @GetMapping
    // An explicit id: the default "list" would renumber the list operations the UI client already uses
    @Operation(operationId = "listSurveyAppointments",
            summary = "List scheduled survey appointments (SALE, SALE_LEADER, SALES_MANAGER, ADMIN, "
            + "SUPER_ADMIN)",
            description = "scope=mine (default): the caller's own appointments; all: every appointment, optionally "
                    + "of one surveyor (not for a SALE). Ordered by group (OVERDUE, TODAY, UPCOMING; Vietnam days), "
                    + "start, id. The items hold no phone, address, coordinates, access note or on-site contact.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "One page of appointments",
                    content = @Content(schema = @Schema(implementation = SurveyPageResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED on scope, surveyorUserId (only with "
                    + "scope all), page or size; MALFORMED_REQUEST: the query cannot be read",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not sale staff or ADMIN, or a SALE asked "
                    + "for scope all",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<SurveyPageResponse> list(
            @Parameter(schema = @Schema(allowableValues = {"mine", "all"}, defaultValue = "mine"))
            @RequestParam(name = "scope", defaultValue = "mine")
            @Pattern(regexp = "mine|all", message = "Scope must be mine or all.") String scope,
            @Parameter(description = "Only with scope=all: the appointments of this surveyor",
                    schema = @Schema(minLength = 1, maxLength = 26))
            @RequestParam(name = "surveyorUserId", required = false)
            @Size(min = 1, max = 26, message = "Surveyor must be 1 to 26 characters.") String surveyorUserId,
            @Parameter(description = "Zero-based page number")
            @RequestParam(name = "page", defaultValue = "0")
            @Min(value = 0, message = "Page must be 0 or more.") int page,
            @Parameter(description = "Appointments per page, 1 to 100")
            @RequestParam(name = "size", defaultValue = "20")
            @Min(value = 1, message = "Size must be from 1 to 100.")
            @Max(value = 100, message = "Size must be from 1 to 100.") int size) {
        SurveyListQuery query = new SurveyListQuery(SurveyListScope.valueOf(scope.toUpperCase(Locale.ROOT)),
                Optional.ofNullable(surveyorUserId), page, size);
        return ResponseEntity.ok(responseConverter.toPage(queryUseCase.list(viewerResolver.current(), query)));
    }

    /**
     * POST /api/v1/staff/survey-appointments/{appointmentId}/changes
     * <p>
     * Change the time, place, access note or on-site contact with a reason (survey-schedule US-2 AC-1).
     */
    @PostMapping("/{appointmentId}/changes")
    @Operation(summary = "Change a scheduled survey appointment (SALE: own leads only; SALE_LEADER, SALES_MANAGER, "
            + "ADMIN, SUPER_ADMIN)",
            description = "Every editable value plus a reason; a new revision keeps them and the earlier ones stay. "
                    + "A change of start, duration or place removes the owner's confirmation. A change of time "
                    + "lists overlapping appointments of the surveyor.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The survey block, the lead and its History entry",
                    content = @Content(schema = @Schema(implementation = SurveyCommandResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED on a body field (a missing key is "
                    + "required), or without field: Nothing changed; MALFORMED_REQUEST",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not sale staff or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: no such appointment, or the caller may not "
                    + "see its lead",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION (field expectedLeadVersion or "
                    + "expectedAppointmentVersion) or INVALID_STATE_TRANSITION (field status): not scheduled",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "422", description = "SURVEYOR_INELIGIBLE: the surveyor can no longer take "
                    + "leads",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "429", description = "RATE_LIMITED: too many commands of this caller "
                    + "at the same time; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<SurveyCommandResponse> change(@PathVariable("appointmentId") String appointmentId,
                                                        @Valid @RequestBody ChangeAppointmentRequest request) {
        return ResponseEntity.ok(responseConverter.toCommand(commandUseCase.change(viewerResolver.current(),
                requestConverter.toCommand(appointmentId, request))));
    }

    /**
     * POST /api/v1/staff/survey-appointments/{appointmentId}/confirmation
     * <p>
     * Record or remove the owner's confirmation (survey-schedule US-1 AC-5).
     */
    @PostMapping("/{appointmentId}/confirmation")
    @Operation(summary = "Record or remove the owner's confirmation (SALE: own leads only; SALE_LEADER, "
            + "SALES_MANAGER, ADMIN, SUPER_ADMIN)",
            description = "The same value again changes nothing: 200 with historyEntry null and the lead version "
                    + "unchanged.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The survey block, the lead and its History entry",
                    content = @Content(schema = @Schema(implementation = SurveyCommandResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED on a body field; MALFORMED_REQUEST",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not sale staff or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: no such appointment, or the caller may not "
                    + "see its lead",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION or INVALID_STATE_TRANSITION",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "422", description = "SURVEYOR_INELIGIBLE: the surveyor can no longer take "
                    + "leads",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "429", description = "RATE_LIMITED: too many commands of this caller "
                    + "at the same time; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<SurveyCommandResponse> confirmation(@PathVariable("appointmentId") String appointmentId,
                                                              @Valid @RequestBody ConfirmationRequest request) {
        return ResponseEntity.ok(responseConverter.toCommand(commandUseCase.setConfirmation(viewerResolver.current(),
                requestConverter.toCommand(appointmentId, request))));
    }

    /**
     * POST /api/v1/staff/survey-appointments/{appointmentId}/cancellation
     * <p>
     * Cancel with a reason (survey-schedule US-2 AC-2); the lead goes back to CONTACTED unless the survey record of its
     * current visit can still be completed.
     */
    @PostMapping("/{appointmentId}/cancellation")
    @Operation(summary = "Cancel a scheduled survey appointment (SALE: own leads only; SALE_LEADER, SALES_MANAGER, "
            + "ADMIN, SUPER_ADMIN)",
            description = "The lead stays SURVEY_SCHEDULED while the survey record of its current visit can still be "
                    + "completed, else goes back to CONTACTED. An overdue appointment can be cancelled; the surveyor "
                    + "need not be eligible.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The survey block, the lead and its History entry",
                    content = @Content(schema = @Schema(implementation = SurveyCommandResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED on cancelReason or description; "
                    + "MALFORMED_REQUEST",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not sale staff or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: no such appointment, or the caller may not "
                    + "see its lead",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION or INVALID_STATE_TRANSITION",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "429", description = "RATE_LIMITED: too many commands of this caller "
                    + "at the same time; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<SurveyCommandResponse> cancel(@PathVariable("appointmentId") String appointmentId,
                                                        @Valid @RequestBody CancelAppointmentRequest request) {
        return ResponseEntity.ok(responseConverter.toCommand(commandUseCase.cancel(viewerResolver.current(),
                requestConverter.toCommand(appointmentId, request))));
    }

    /**
     * POST /api/v1/staff/survey-appointments/{appointmentId}/visit
     * <p>
     * Record that someone reached the property (survey-schedule US-3 AC-1, AC-1a).
     */
    @PostMapping("/{appointmentId}/visit")
    @Operation(summary = "Record the visit of a scheduled survey appointment (SALE: own visit only; SALE_LEADER, "
            + "SALES_MANAGER, ADMIN, SUPER_ADMIN also for others)",
            description = "An own record is the current surveyor's visit, who held the appointment at arrivedAt and "
                    + "can take leads now. Every other record is a proxy record of a manager with proxy.reason and "
                    + "proxy.basis. The lead stays SURVEY_SCHEDULED.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The survey block, the lead and its History entry",
                    content = @Content(schema = @Schema(implementation = SurveyCommandResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED on arrivedAt, note, "
                    + "performedByUserId, proxy or proxy.*; MALFORMED_REQUEST",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not sale staff or ADMIN, or a SALE records "
                    + "a visit for someone else or a proxy record",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: no such appointment, or the caller may not "
                    + "see its lead",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION or INVALID_STATE_TRANSITION",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "422", description = "PERFORMER_MISMATCH (field performedByUserId): that "
                    + "person did not hold the appointment then; SURVEYOR_INELIGIBLE (field performedByUserId): an "
                    + "own record by someone who can no longer take leads",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "429", description = "RATE_LIMITED: too many commands of this caller "
                    + "at the same time; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<SurveyCommandResponse> visit(@PathVariable("appointmentId") String appointmentId,
                                                       @Valid @RequestBody RecordVisitRequest request) {
        return ResponseEntity.ok(responseConverter.toCommand(commandUseCase.recordVisit(viewerResolver.current(),
                requestConverter.toCommand(appointmentId, request))));
    }

    /**
     * POST /api/v1/staff/survey-appointments/{appointmentId}/checklists
     * <p>
     * Start a survey checklist on the lead's current visit (survey-checklist US-1 AC-1, BR-14).
     */
    @PostMapping("/{appointmentId}/checklists")
    @Operation(operationId = "startSurveyChecklist",
            summary = "Start a survey checklist on the current visit (the lead's eligible assignee only)",
            description = "A DRAFT with every field unknown, held by the caller. An assignee who did not perform the "
                    + "visit sends an intake declaration (reason and basis); the performer sends intake null. Unknown "
                    + "keys are refused. The lead's status and version do not change.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "The checklist, the lead and its History entry",
                    content = @Content(schema = @Schema(implementation = ChecklistStartedResponse.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED on intake or intake.* (a missing or "
                    + "unknown key too); MALFORMED_REQUEST",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not sale staff or ADMIN, or not the lead's "
                    + "assignee",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: no such appointment, or the caller may not "
                    + "see its lead",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "CHECKLIST_NOT_ALLOWED (field appointmentId: not the "
                    + "lead's current visit; intent, allowedValues [LONG_TERM_RENT]; status, allowedValues "
                    + "[SURVEY_SCHEDULED]); CHECKLIST_ALREADY_STARTED",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "422", description = "SURVEYOR_INELIGIBLE: the assignee can no longer take "
                    + "leads",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "429", description = "RATE_LIMITED: too many commands of this caller "
                    + "at the same time; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait",
                            schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<ChecklistStartedResponse> startChecklist(
            @PathVariable("appointmentId") String appointmentId, @RequestBody ChecklistStartRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(checklistResponseConverter.toStarted(
                checklistCommandUseCase.start(viewerResolver.current(),
                        checklistRequestConverter.toCommand(appointmentId, request))));
    }
}
