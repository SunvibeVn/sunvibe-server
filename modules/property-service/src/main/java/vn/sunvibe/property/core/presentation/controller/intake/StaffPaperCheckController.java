package vn.sunvibe.property.core.presentation.controller.intake;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContext;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckContextUseCase;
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
    private final IntakeActorResolver actors;

    @GetMapping("/paper-check-context")
    @Operation(summary = "What a checker reads before calling or meeting the landlord: the evidence that waits, else the latest"
            + " acceptance; writes an access log row")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The evidence beside the landlord's record, with signals and earlier"
                    + " refusals"),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "OWNER_CHECK_NOT_ALLOWED: the caller worked on this lead or its"
                    + " evidence, or the caller is no SALES_MANAGER or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "The lead does not exist or is not visible, or the intake is off",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "OWNER_PATH_CLOSED, or INTAKE_STATE when nothing waits and nothing was"
                    + " accepted",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public PaperCheckContext readPaperCheckContext(@PathVariable("leadId") String leadId) {
        return contexts.read(leadId, actors.current());
    }

}
