package vn.sunvibe.brokerage.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Which public photos the owner allows now (brokerage-agreement BR-9, BR-12; E05-S6 spec S6-D7; E05-S9a spec S9a-D4):
 * each item answered on its own, true only while Sunvibe may advertise the unit, the version that counts gives it and
 * the owner has not withdrawn it.
 */
@Schema(name = "BrokerageAgreementAdvertisingPhotoConsent", description = "Each item is answered on its own: true only"
        + " while Sunvibe may advertise the unit, the version that counts gives it, and the owner has not withdrawn it"
        + " (a withdrawal dated on or after the signing date of the version in effect)")
public record BrokerageAgreementAdvertisingPhotoConsentResponse(
        @Schema(description = "Photos of the interior and common areas may be public now: advertising allowed, given by"
                + " the version that counts, and not withdrawn")
        boolean interior,
        @Schema(description = "Photos of the exterior may be public now: advertising allowed, given by the version that"
                + " counts, and not withdrawn")
        boolean exterior) {
}
