package vn.sunvibe.listing.core.presentation.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The reporter's consent to be contacted about the report (listing-detail BR-11; E07-S2 spec 4.1, 5.4), sent with a
 * contact: accepted, for the version of the sentence the page showed. The service checks the version against the current
 * one and answers {@code consent.noticeVersion} when it differs. Its text names no value.
 */
@Schema(name = "ListingReportConsentInput")
public record ListingReportConsentInput(
        @NotNull @AssertTrue
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "true: the reporter agrees to be contacted about this report; false is refused")
        Boolean accepted,
        @NotBlank @Size(max = 40)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minLength = 1, maxLength = 40,
                description = "The version of the consent sentence the page showed; the current one is"
                        + " listing-report-2026-11-14")
        String noticeVersion) {

    @Override
    public String toString() {
        return "ListingReportConsentInput[hidden]";
    }
}
