package vn.sunvibe.brokerage.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Which public photos the owner allows now (brokerage-agreement BR-9, BR-12; E05-S6 spec S6-D7): each true only while
 * Sunvibe may advertise the unit, the version that counts gives it and no later withdrawal took it back (E05-S9b spec
 * S9b-D4). The text stands on the schema, so the property of the advertising answer stays a bare reference.
 */
@Schema(name = "BrokerageAgreementAdvertisingPhotoConsent", description = "Which photos of the unit may be public now."
        + " Each item is answered on its own: after a withdrawal the exterior may be on while the interior is off")
public record BrokerageAgreementAdvertisingPhotoConsentResponse(
        @Schema(description = "Photos of the interior and common areas may be public now")
        boolean interior,
        @Schema(description = "Photos of the exterior may be public now")
        boolean exterior) {
}
