package vn.sunvibe.property.core.presentation.controller.intake;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.property.core.application.usecase.intake.IntakeBlockView;
import vn.sunvibe.property.core.application.usecase.intake.LandlordEvidenceUseCase;
import vn.sunvibe.property.core.application.usecase.intake.LandlordReadUseCase;
import vn.sunvibe.property.core.application.usecase.intake.LandlordView;
import vn.sunvibe.property.core.presentation.converter.LandlordRequestConverter;
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordCorrectionRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordEvidenceRequest;
import vn.sunvibe.property.core.presentation.resolver.IntakeActorResolver;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

/**
 * The landlord without an account of a lead's intake (property-create paper-owner spec 7.1). The path rules of the commands
 * stand in {@code SecurityConfig}, so that a role is refused before its body is read; the assignee is checked in the use case.
 */
@RestController
@RequestMapping(StaffInventoryIntakeController.PATH)
@RequiredArgsConstructor
@Tag(name = "Inventory intake")
@PreAuthorize("hasAnyRole('SALE','SALE_LEADER','SALES_MANAGER','ADMIN')")
public class StaffLandlordController {

    private final LandlordEvidenceUseCase evidence;
    private final LandlordReadUseCase reads;
    private final LandlordRequestConverter converter;
    private final IntakeActorResolver actors;

    @GetMapping("/landlord")
    @Operation(summary = "The landlord of a lead's evidence on paper, as recorded on this lead; writes an access log row")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "NONE with no values on a lead without evidence"),
            @ApiResponse(responseCode = "400", description = "MALFORMED_REQUEST: the query cannot be read",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not staff",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "The lead does not exist or is not visible, or the intake is off",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public LandlordView readLandlord(@PathVariable("leadId") String leadId,
                                     @Parameter(description = "Managers only: another accepted evidence of this lead than the"
                                             + " latest; ignored for the lead's assignee and its latest recorder")
                                     @RequestParam(name = "proofId", required = false) String proofId) {
        return reads.read(leadId, actors.current(), proofId);
    }

    @PutMapping("/landlord-evidence")
    @Operation(summary = "Record what the paper of a landlord without an account says; it waits for a check and ends what stood on"
            + " the row before")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The block, the same for a known phone and a new one"),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED with its fields, MALFORMED_REQUEST, or"
                    + " LANDLORD_CONTACT_NOT_ACCEPTED on phone",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "INTAKE_NOT_ASSIGNEE, or the caller is not staff",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "The lead does not exist or is not visible, or the intake is off",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "OWNER_PATH_CLOSED, INTAKE_STATE, LANDLORD_ALREADY_CHECKED,"
                    + " INTAKE_GATE_FAILED, LANDLORD_NOT_OF_RESULT or CONCURRENT_MODIFICATION",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "429", description = "LANDLORD_EVIDENCE_LIMIT: too many attempts on this lead or by this"
                    + " caller",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; no evidence was stored, but the attempt may count for the limit; send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait", schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public IntakeBlockView recordLandlordEvidence(@PathVariable("leadId") String leadId,
                                                  @Valid @RequestBody LandlordEvidenceRequest request) {
        return evidence.record(leadId, actors.current(), converter.toCommand(request));
    }

    @PostMapping("/landlord-evidence/corrections")
    @PreAuthorize("hasAnyRole('SALES_MANAGER','ADMIN')")
    @Operation(summary = "Correct accepted evidence of the same landlord; the home of the lead's result stops until somebody else has"
            + " checked the new evidence and the assignee has restored")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The block; the new evidence waits for its check"),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED with its fields, or MALFORMED_REQUEST. A phone is no"
                    + " field of it",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is no SALES_MANAGER or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "The lead or its evidence does not exist or is not visible, or the"
                    + " intake is off",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "INTAKE_STATE when the current intake has no accepted evidence in force,"
                    + " INTAKE_GATE_FAILED, CONCURRENT_MODIFICATION, or LANDLORD_RECHECK_PENDING while the landlord has no phone",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait", schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public IntakeBlockView correctLandlordEvidence(@PathVariable("leadId") String leadId,
                                                   @Valid @RequestBody LandlordCorrectionRequest request) {
        return evidence.correct(leadId, actors.current(), converter.toCommand(request));
    }
}
