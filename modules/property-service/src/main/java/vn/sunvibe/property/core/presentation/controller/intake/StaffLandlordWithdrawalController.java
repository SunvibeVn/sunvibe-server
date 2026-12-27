package vn.sunvibe.property.core.presentation.controller.intake;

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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.property.core.application.usecase.intake.LandlordWithdrawalResult;
import vn.sunvibe.property.core.application.usecase.intake.LandlordWithdrawalUseCase;
import vn.sunvibe.property.core.presentation.converter.LandlordRequestConverter;
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordWithdrawalRequest;
import vn.sunvibe.property.core.presentation.resolver.IntakeActorResolver;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

/**
 * What a landlord withdraws, as staff record it (property-create paper-owner spec 4.7, 7.1). Who may do it on this lead, and
 * with which scope, is asked in the use case.
 */
@RestController
@RequestMapping(StaffInventoryIntakeController.PATH + "/landlord-withdrawals")
@RequiredArgsConstructor
@Tag(name = "Inventory intake")
@PreAuthorize("hasAnyRole('SALE','SALE_LEADER','SALES_MANAGER','ADMIN')")
public class StaffLandlordWithdrawalController {

    private final LandlordWithdrawalUseCase withdrawals;
    private final LandlordRequestConverter converter;
    private final IntakeActorResolver actors;

    @PostMapping
    @Operation(summary = "Record that the landlord withdrew the home of this lead, or stopped all of their homes; it is stored"
            + " while the intake or the paper path is off, and as often as it is said")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "What stopped"),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED with its fields, or MALFORMED_REQUEST",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "INTAKE_NOT_ASSIGNEE, OWNER_CHECK_NOT_ALLOWED for a stop of every home"
                    + " by a SALE, or the caller is not staff",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "The lead or the evidence does not exist or is not visible",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "NOTHING_TO_WITHDRAW: no landlord was ever named on this lead;"
                    + " CONCURRENT_MODIFICATION; or AFFECTED_PROPERTIES_CHANGED: another number of homes would stop",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait", schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public LandlordWithdrawalResult recordWithdrawal(@PathVariable("leadId") String leadId,
                                                     @Valid @RequestBody LandlordWithdrawalRequest request) {
        return withdrawals.withdraw(leadId, actors.current(), converter.toCommand(request));
    }
}
