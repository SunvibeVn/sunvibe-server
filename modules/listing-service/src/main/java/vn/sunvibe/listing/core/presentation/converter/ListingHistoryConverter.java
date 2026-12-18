package vn.sunvibe.listing.core.presentation.converter;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.query.ListingHistoryView;
import vn.sunvibe.listing.core.presentation.dto.response.ListingHistoryItemResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingHistoryResponse;

/**
 * A page of a listing's history into its answer (listing-publish E06-S16a spec 4.3, E06S16a-D7): a pure function of its
 * arguments; a row without an actor is {@code SYSTEM}, any other {@code STAFF}.
 */
@Component
public class ListingHistoryConverter {

    public ListingHistoryResponse toResponse(ListingHistoryView view) {
        return new ListingHistoryResponse(view.items().stream()
                .map(item -> new ListingHistoryItemResponse(item.action().name(), item.revisionNoOrNull(),
                        item.system() ? "SYSTEM" : "STAFF", item.actorNameOrNull(), item.occurredAt()))
                .toList(), view.hasMore(), view.nextCursorOrNull());
    }
}
