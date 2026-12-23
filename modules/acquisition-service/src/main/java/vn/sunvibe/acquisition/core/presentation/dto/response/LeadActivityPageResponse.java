package vn.sunvibe.acquisition.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * DTO - LeadActivityPageResponse (Record)
 * <p>
 * One page of the History of a lead, newest first (acquisition-owner-lead-queue history-pages spec 3.1).
 */
@Schema(description = "One page of the history of an owner lead, newest first")
public record LeadActivityPageResponse(
        @Schema(description = "At most 50 entries, newest first; the detail lists the same entries oldest first",
                requiredMode = Schema.RequiredMode.REQUIRED)
        List<LeadActivityResponse> items,
        @Schema(description = "Entries of the whole history of the lead", requiredMode = Schema.RequiredMode.REQUIRED)
        long totalElements,
        @Schema(description = "Whether older entries exist", requiredMode = Schema.RequiredMode.REQUIRED)
        boolean hasMore,
        @Schema(description = "Send it as cursor to get the next, older page; null on the last page. Its content has "
                + "no meaning for a client", nullable = true, requiredMode = Schema.RequiredMode.REQUIRED)
        String nextCursor) {

    public LeadActivityPageResponse {
        items = List.copyOf(items);
    }
}
