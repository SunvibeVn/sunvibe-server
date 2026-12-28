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
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordContactCheckRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordContactRequest;
import vn.sunvibe.property.core.presentation.dto.request.landlord.LandlordLeadPhoneRequest;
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

    @PostMapping("/lead-phone-restoration")
    @Operation(summary = "Let the own phone of this lead count as an independent number again, after a release of the landlord's"
            + " phone had taken it away. For a checker who had no part in the landlord's record and did not release the phone; the"
            + " contact goes on waiting for its check")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "What the read of the landlord answers this caller"),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED with its fields, or MALFORMED_REQUEST",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is no SALES_MANAGER or ADMIN, or OWNER_CHECK_NOT_ALLOWED: they had"
                    + " a part in the landlord's record or released its phone",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "The lead does not exist or is not visible, it has no such evidence on"
                    + " paper, or the intake is off",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "LANDLORD_RECHECK_STATE: no release of this landlord's phone took the"
                    + " number of the lead away, or it counts again already; or CONCURRENT_MODIFICATION",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored; send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait", schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public LandlordView restoreLeadPhone(@PathVariable("leadId") String leadId,
                                         @Valid @RequestBody LandlordLeadPhoneRequest request) {
        return contacts.restoreLeadPhone(leadId, actors.current(), converter.toCommand(request));
    }

    @PostMapping("/contact-check")
    @Operation(summary = "Say that the landlord was reached after the contact changed, and which contact is right; every home whose"
            + " evidence still stands goes on, and nothing has to be restored. Or keep only that staff sent this lead. For a checker"
            + " who had no part in the landlord's record")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "What the read of the landlord answers this caller, after the check"),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED with its fields, also for a field that the outcome"
                    + " needs or does not take; MALFORMED_REQUEST; PAPER_CHECK_INCOMPLETE with the fields that keep the check from"
                    + " being enough; or LANDLORD_CONTACT_NOT_ACCEPTED: the phone that would be in use is a staff phone",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is no SALES_MANAGER or ADMIN, or OWNER_CHECK_NOT_ALLOWED: they had"
                    + " a part in the landlord's record",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "The lead does not exist or is not visible, it has no such accepted"
                    + " evidence, or the intake is off",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "LANDLORD_RECHECK_STATE: the contact waits for no check, no new value"
                    + " waits, or the landlord would have no phone; LANDLORD_NUMBER_TAKEN on phone: another landlord has the new"
                    + " number all the same; or CONCURRENT_MODIFICATION",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored; send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait", schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public LandlordView checkContact(@PathVariable("leadId") String leadId,
                                     @Valid @RequestBody LandlordContactCheckRequest request) {
        return contacts.check(leadId, actors.current(), converter.toCommand(request));
    }
}
