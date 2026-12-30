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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.property.core.application.usecase.intake.IntakeBlockView;
import vn.sunvibe.property.core.application.usecase.intake.OldConfirmationAnswerUseCase;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContext;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContextUseCase;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckUseCase;
import vn.sunvibe.property.core.presentation.converter.LandlordRequestConverter;
import vn.sunvibe.property.core.presentation.dto.request.landlord.OldConfirmationAnswerRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.PaperCheckCancellationRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.PaperCheckRefusalRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.PaperCheckRequest;
import vn.sunvibe.property.core.presentation.resolver.IntakeActorResolver;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

/**
 * The check of a landlord's paper by an independent manager (property-create paper-owner spec 5.1, 7.1). A SALE_LEADER is no
 * checker here, unlike on the account's path; whether this manager is independent of the lead is asked in the use case.
 */
@RestController
@RequestMapping(StaffInventoryIntakeController.PATH)
@RequiredArgsConstructor
@Tag(name = "Inventory intake")
@PreAuthorize("hasAnyRole('SALES_MANAGER','ADMIN')")
public class StaffPaperCheckController {

    private final PaperCheckContextUseCase contexts;
    private final PaperCheckUseCase checks;
    private final OldConfirmationAnswerUseCase oldConfirmations;
    private final LandlordRequestConverter converter;
    private final IntakeActorResolver actors;

    @GetMapping("/paper-check-context")
    @Operation(summary = "What a checker reads before calling or meeting the landlord: the evidence that waits, else the latest"
            + " acceptance; writes an access log row")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The evidence beside the landlord's record, with signals and earlier"
                    + " refusals"),
            @ApiResponse(responseCode = "400", description = "MALFORMED_REQUEST: the query cannot be read",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "OWNER_CHECK_NOT_ALLOWED: the caller worked on this lead or its"
                    + " evidence; CASE_NOT_ALLOWED: the lead waits behind another one in a decided"
                    + " case, and the caller worked on that one or its evidence; or the caller is no SALES_MANAGER or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "The lead does not exist or is not visible, the intake is off, or proofId"
                    + " names no evidence of this lead that waits or was accepted and not cancelled",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "OWNER_PATH_CLOSED, or INTAKE_STATE when nothing waits and nothing was"
                    + " accepted",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public PaperCheckContext readPaperCheckContext(
            @PathVariable("leadId") String leadId,
            @Parameter(description = "Other evidence of this lead to read about: evidence that waits, or that was accepted and not"
                    + " cancelled")
            @RequestParam(name = "proofId", required = false) String proofId) {
        return contexts.read(leadId, actors.current(), proofId);
    }

    @PostMapping("/paper-check")
    @Operation(summary = "Accept the evidence after a call to the landlord or a meeting with them")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The block"),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED, MALFORMED_REQUEST, PAPER_CHECK_INCOMPLETE with the"
                    + " fields that are missing for an acceptance, or LANDLORD_CONTACT_NOT_ACCEPTED",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "OWNER_CHECK_NOT_ALLOWED: the caller worked on this lead or its"
                    + " evidence; CASE_NOT_ALLOWED: the lead waits behind another one in a decided"
                    + " case, and the caller worked on that one or its evidence; or the caller is no SALES_MANAGER or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "The lead or its evidence does not exist or is not visible, or the"
                    + " intake is off",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "OWNER_PATH_CLOSED, INTAKE_STATE, INTAKE_GATE_FAILED,"
                    + " LANDLORD_PHONE_DIFFERS, LANDLORD_RECHECK_PENDING, CONCURRENT_MODIFICATION, or LANDLORD_AGREEMENT_OPEN: the"
                    + " landlord no longer wants the stopped home let while a unit of it has an unfinished agreement",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait", schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public IntakeBlockView acceptPaper(@PathVariable("leadId") String leadId, @Valid @RequestBody PaperCheckRequest request) {
        return checks.accept(leadId, actors.current(), converter.toCommand(request));
    }

    @PostMapping("/paper-check/refusal")
    @Operation(summary = "Refuse the evidence, with the reason the Sale is told; an open row goes back to DRAFT")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The block"),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED, MALFORMED_REQUEST, or PAPER_CHECK_INCOMPLETE on"
                    + " reason: the phone is not outdated",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "OWNER_CHECK_NOT_ALLOWED: the caller worked on this lead or its"
                    + " evidence, or has refused here before with a reason that counts;"
                    + " CASE_NOT_ALLOWED: the lead waits behind another one in a decided case, and the caller worked on that one or"
                    + " its evidence; or the caller is no SALES_MANAGER or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "The lead or its evidence does not exist or is not visible, or the"
                    + " intake is off",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "OWNER_PATH_CLOSED, INTAKE_STATE or CONCURRENT_MODIFICATION",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait", schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public IntakeBlockView refusePaper(@PathVariable("leadId") String leadId,
                                       @Valid @RequestBody PaperCheckRefusalRequest request) {
        return checks.refuse(leadId, actors.current(), converter.toCommand(request));
    }

    @PostMapping("/paper-check/cancellation")
    @Operation(summary = "Cancel an acceptance that named the wrong person, before the intake is completed")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The block"),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED or MALFORMED_REQUEST",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "OWNER_CHECK_NOT_ALLOWED: the caller worked on this lead or its"
                    + " evidence; CASE_NOT_ALLOWED: the caller worked on the other side of a decided case; or the caller is no"
                    + " SALES_MANAGER or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "The lead or its evidence does not exist or is not visible, or the"
                    + " intake is off",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "OWNER_PATH_CLOSED, INTAKE_STATE or CONCURRENT_MODIFICATION",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait", schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public IntakeBlockView cancelPaperCheck(@PathVariable("leadId") String leadId,
                                            @Valid @RequestBody PaperCheckCancellationRequest request) {
        return checks.cancel(leadId, actors.current(), converter.toCommand(request));
    }

    @PostMapping("/paper-check/old-confirmations")
    @Operation(summary = "Store what the landlord on paper says about the accounts that once confirmed this lead: one answer for all"
            + " of them. The block stays as it is; the check context shows the answer")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The block"),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED, also for a field that does not belong to the answer,"
                    + " MALFORMED_REQUEST, or PAPER_CHECK_INCOMPLETE with the fields that keep the call or the meeting from being"
                    + " enough",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "OWNER_CHECK_NOT_ALLOWED: the caller worked on this lead, its evidence or"
                    + " its latest evidence on paper; CASE_NOT_ALLOWED: the lead waits behind another one in a decided"
                    + " case, and the caller worked on that one or its evidence; or the caller is no SALES_MANAGER or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "The lead or its evidence does not exist or is not visible, or the"
                    + " intake is off",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "OWNER_PATH_CLOSED; INTAKE_STATE: there is nothing to answer about, or"
                    + " AGREED with evidence that can neither be accepted nor was; or CONCURRENT_MODIFICATION: AGREED while the lead's"
                    + " latest evidence names another landlord, or, for every answer, another change held the landlord's record;"
                    + " nothing was stored",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait", schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public IntakeBlockView answerOldConfirmations(@PathVariable("leadId") String leadId,
                                                  @Valid @RequestBody OldConfirmationAnswerRequest request) {
        return oldConfirmations.answer(leadId, actors.current(), converter.toCommand(request));
    }
}
