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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.property.core.application.usecase.intake.LandlordContactUseCase;
import vn.sunvibe.property.core.application.usecase.intake.LandlordView;
import vn.sunvibe.property.core.presentation.converter.LandlordRequestConverter;
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordContactRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordPhoneReleaseRequest;
import vn.sunvibe.property.core.presentation.resolver.IntakeActorResolver;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;

/**
 * The contact of a landlord whose evidence was accepted, for managers (property-create paper-owner spec 4.6, 7.1). The path rules
 * stand in {@code SecurityConfig}, so that a role is refused before its body is read.
 */
@RestController
@RequestMapping(StaffInventoryIntakeController.PATH + "/landlord")
@RequiredArgsConstructor
@Tag(name = "Inventory intake")
@PreAuthorize("hasAnyRole('SALES_MANAGER','ADMIN')")
public class StaffLandlordContactController {

    private final LandlordContactUseCase contacts;
    private final LandlordRequestConverter converter;
    private final IntakeActorResolver actors;

    @PutMapping("/contact")
    @Operation(summary = "Change the name or phone of a landlord whose evidence was accepted; the new value waits, and every home of"
            + " the landlord pauses, until somebody else has checked the contact. Also on a closed lead")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "What the read of the landlord answers this caller, after the change"),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED with its fields, MALFORMED_REQUEST,"
                    + " LANDLORD_UNCHANGED, or LANDLORD_CONTACT_NOT_ACCEPTED on phone",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is no SALES_MANAGER or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "The lead does not exist or is not visible, it has no such accepted"
                    + " evidence, or the intake is off",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION; AFFECTED_PROPERTIES_CHANGED: another number of"
                    + " homes would pause; LANDLORD_NUMBER_TAKEN, with the entries phone and holder.USED or holder.UNUSED when the"
                    + " holder is known; or LANDLORD_DEAD_END, with the entries checkersLeft and leadNumbersLeft for whichever is 0,"
                    + " until deadEndConfirmed is true",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "429", description = "LANDLORD_EVIDENCE_LIMIT: too many attempts by this caller",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; no contact was stored, but the attempt may count for the limit; send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait", schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public LandlordView changeContact(@PathVariable("leadId") String leadId, @Valid @RequestBody LandlordContactRequest request) {
        return contacts.change(leadId, actors.current(), converter.toCommand(request));
    }

    @PostMapping("/phone-release")
    @Operation(summary = "Give up the phone of a landlord whose evidence was accepted, so that another landlord can have it; every"
            + " home of the landlord pauses until somebody else has checked a new contact. Also on a closed lead")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "What the read of the landlord answers this caller, after the release"),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED with its fields, MALFORMED_REQUEST, or"
                    + " LANDLORD_UNCHANGED: the landlord has no phone",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is no SALES_MANAGER or ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "The lead does not exist or is not visible, it has no such accepted"
                    + " evidence, or the intake is off",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION; AFFECTED_PROPERTIES_CHANGED: another number of"
                    + " homes would pause; or LANDLORD_DEAD_END, with the entries checkersLeft and leadNumbersLeft for whichever is"
                    + " 0, until deadEndConfirmed is true",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "429", description = "LANDLORD_EVIDENCE_LIMIT: too many attempts by this caller",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; the phone was not released, but the attempt may count for the limit; send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait", schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public LandlordView releasePhone(@PathVariable("leadId") String leadId, @Valid @RequestBody LandlordPhoneReleaseRequest request) {
        return contacts.release(leadId, actors.current(), converter.toCommand(request));
    }
}
