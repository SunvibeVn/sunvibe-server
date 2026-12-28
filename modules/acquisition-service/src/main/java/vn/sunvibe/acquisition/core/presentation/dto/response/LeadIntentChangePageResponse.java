package vn.sunvibe.acquisition.core.presentation.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * DTO - LeadIntentChangePageResponse (Record)
 * <p>
 * One page of the older requirement changes of a lead, newest first (acquisition-owner-lead-queue intent-changes-limit
 * spec 4.2).
 */
@Schema(description = "One page of the older requirement changes of an owner lead, newest first")
public record LeadIntentChangePageResponse(
        @Schema(description = "At most 20 changes, newest first", requiredMode = Schema.RequiredMode.REQUIRED)
        List<OwnerLeadDetailResponse.IntentChangeResponse> items,
        @Schema(description = "Whether changes older than the last item exist; send its newIntentCycle as beforeCycle "
                + "to get them", requiredMode = Schema.RequiredMode.REQUIRED)
        boolean hasMore) {

    public LeadIntentChangePageResponse {
        items = List.copyOf(items);
    }

    /** Reason and basis are staff text: never print them. */
    @Override
    public String toString() {
        return "LeadIntentChangePageResponse[" + items.size() + " items]";
    }
}
