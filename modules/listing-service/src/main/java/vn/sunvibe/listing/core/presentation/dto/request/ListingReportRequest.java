package vn.sunvibe.listing.core.presentation.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import vn.sunvibe.listing.core.domain.model.report.ListingReportCategory;

/**
 * A visitor's report of a listing, without an account (listing-detail US-8, BR-11; E07-S2 spec 4.1, 5.4). The bean rules
 * bound the sizes; the service checks the rest (the code's form, the description of {@code OTHER}, the contact's form,
 * the consent's version). An optional field is omitted, not null in the contract (E07S2-D12). No actor, address or time:
 * the server takes them. Unknown properties are ignored. The description and the contact are private (listing BR-13):
 * the text of a request names no value.
 */
@Schema(name = "ListingReportRequest")
public record ListingReportRequest(
        @NotBlank @Size(max = 32)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minLength = 1, maxLength = 32,
                description = "The public code of the listing, as its page shows it")
        String listingCode,
        @NotNull
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The reason of the report")
        ListingReportCategory category,
        @Size(max = 1000)
        @Schema(maxLength = 1000, description = "Private. Optional: at most 1,000 characters, trimmed, no U+0000; at"
                + " least 20 when the category is OTHER, which needs one")
        String description,
        @Size(max = 254)
        @Schema(maxLength = 254, description = "Private. Optional: a Vietnamese phone number or an e-mail address to be"
                + " contacted at; it needs the consent")
        String contact,
        @Valid
        ListingReportConsentInput consent) {

    /** listing BR-13: never the code, description, contact or consent. */
    @Override
    public String toString() {
        return "ListingReportRequest[hidden]";
    }
}
