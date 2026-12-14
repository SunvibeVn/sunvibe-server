package vn.sunvibe.listing.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The answer to every valid report (listing-detail E07-S2 spec 4.1, E07S2-D12): it says nothing of whether the report was
 * stored, absorbed or dropped, and names no report. It carries the company's contact channel, the same for every code
 * and category, or null when the environment sets none (E07S2-D2).
 */
@Schema(name = "ListingReportAccepted")
public record ListingReportResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "The company's contact channel, at most 40 characters, the same for every report; null"
                        + " when none is set")
        String companyChannel) {
}
