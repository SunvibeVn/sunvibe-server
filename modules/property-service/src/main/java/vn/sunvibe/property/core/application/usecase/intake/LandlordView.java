package vn.sunvibe.property.core.application.usecase.intake;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

/**
 * The landlord as an assignee reads them (property-create paper-owner spec 5.3): what was typed on this lead, and the stored
 * name and phone only while the current intake's evidence is accepted. It never says that the number was known before.
 */
@Schema(name = "IntakeLandlord")
public record LandlordView(
        @Schema(allowableValues = {"NONE", "REFUSED", "CHECK_REQUIRED", "WITHDRAWN", "STOPPED", "RECHECK_REQUIRED",
                "PROPERTY_PAUSED", "CHECKED"}) String state,
        @Schema(nullable = true, description = "Only when refused", allowableValues = {"DOCUMENT_MISMATCH", "LANDLORD_DENIED",
                "OTHER_PERSON", "OTHER", "DOCUMENT_MISSING", "OUT_OF_SCOPE", "PHONE_OUTDATED"}) String refusalReason,
        @Schema(nullable = true, description = "Null before the first evidence, and when it is no longer kept") String fullName,
        @Schema(nullable = true, description = "Null before the first evidence, and when it is no longer kept") String phone,
        @Schema(nullable = true, allowableValues = {"TITLE_CERTIFICATE", "SALE_CONTRACT", "AUTHORIZATION"}) String documentType,
        @Schema(nullable = true) LocalDate documentDate,
        @Schema(nullable = true) String fileReference) {

    /** The state only: the rest is the landlord's. */
    @Override
    public String toString() {
        return "LandlordView[" + state + "]";
    }
}
