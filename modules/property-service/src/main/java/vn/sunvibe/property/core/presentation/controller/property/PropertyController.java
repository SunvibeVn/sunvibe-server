package vn.sunvibe.property.core.presentation.controller.property;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.sunvibe.property.core.application.command.PropertyCreateCommand;
import vn.sunvibe.property.core.application.usecase.PropertyCreateUseCase;
import vn.sunvibe.property.core.application.usecase.PropertyFindByIdUseCase;
import vn.sunvibe.property.core.domain.model.property.vo.PropertyId;
import vn.sunvibe.property.core.presentation.converter.PropertyCreateRequestConverter;
import vn.sunvibe.property.core.presentation.converter.PropertyCreateResponseConverter;
import vn.sunvibe.property.core.presentation.dto.request.PropertyCreateRequest;
import vn.sunvibe.property.core.presentation.dto.response.PropertyCreateResponse;
import vn.sunvibe.shared.dto.response.error.BaseErrorModel;
import vn.sunvibe.shared.dto.response.error.ErrorResponse;
import vn.sunvibe.shared.security.CurrentPrincipal;

/**
 * Controller - PropertyController (Record version)
 * <p>
 * REST API endpoints cho Property management
 * All DTOs are records.
 */
@RestController
@RequestMapping("/api/v1/properties")
@Slf4j
@RequiredArgsConstructor
public class PropertyController {

    private final PropertyCreateUseCase propertyCreateUseCase;
    private final PropertyFindByIdUseCase propertyFindByIdUseCase;
    private final PropertyCreateRequestConverter requestConverter;
    private final PropertyCreateResponseConverter responseConverter;

    /**
     * POST /api/v1/properties
     * <p>
     * Create a new property.
     *
     * @param request PropertyCreateRequest record from the client
     * @return PropertyCreateResponse record with status 201 CREATED
     */
    @PostMapping
    @Operation(summary = "Create a property for an owner (SALE, SALE_LEADER, SALES_MANAGER, ADMIN, SUPER_ADMIN)")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Property created",
                    content = @Content(schema = @Schema(implementation = PropertyCreateResponse.class))),
            @ApiResponse(responseCode = "400", description = "Invalid request (e.g. ownerId missing or blank: field ownerId)",
                    content = @Content(schema = @Schema(anyOf = {ErrorResponse.class, BaseErrorModel.class}))),
            @ApiResponse(responseCode = "401", description = "Authentication required",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller is not SALE, SALE_LEADER, SALES_MANAGER, ADMIN or SUPER_ADMIN",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "NOT_FOUND: direct create is switched off",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "Property code already exists",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "422", description = "Referenced master data is invalid, or the owner is unknown, inactive or staff",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "503", description = "CHANGE_IN_PROGRESS: another change holds what this one "
                    + "needs; nothing was stored, send the same request again",
                    headers = @Header(name = "Retry-After", description = "Seconds to wait", schema = @Schema(type = "integer")),
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    // auth-roles BR-5: staff only; SUPER_ADMIN passes hasRole('ADMIN') through the role hierarchy
    @PreAuthorize("hasAnyRole('SALE', 'SALE_LEADER', 'SALES_MANAGER', 'ADMIN')")
    public ResponseEntity<PropertyCreateResponse> createProperty(
            @Valid @RequestBody PropertyCreateRequest request) {

        // ==================== Step 1: Map Request -> Command ====================
        PropertyCreateCommand command = requestConverter.toCommand(request, CurrentPrincipal.requireUserId());
        log.debug("Request mapped to command");

        // ==================== Step 2: Execute UseCase ====================
        PropertyId propertyId = propertyCreateUseCase.execute(command);
        log.info("Property created with ID: {}", propertyId);

        // ==================== Step 3: Fetch and Build Response ====================
        var property = propertyFindByIdUseCase.execute(propertyId);

        PropertyCreateResponse response = responseConverter.toResponse(property);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }
}