package vn.sunvibe.listing.core.presentation.converter;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.query.ListingListView;
import vn.sunvibe.listing.core.application.usecase.ListingListQuery;
import vn.sunvibe.listing.core.domain.model.listing.DisplayReason;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.presentation.dto.response.ListingListItemResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingListResponse;

import java.time.LocalDate;

/**
 * The internal list's parameters into its query, and its view into its answer (listing-publish E06-S16a spec 4.1, 4.3):
 * a pure function of its arguments; the codes by name, a null as null.
 */
@Component
public class ListingListConverter {

    public ListingListQuery toQuery(ListingState state, Boolean visible, DisplayReason reason, Boolean reconfirmationDue,
                                    Boolean takedownMarked, LocalDate agreementEndFrom, LocalDate agreementEndTo,
                                    String cursor) {
        return new ListingListQuery(state, visible, reason, reconfirmationDue, takedownMarked, agreementEndFrom,
                agreementEndTo, cursor);
    }

    public ListingListResponse toResponse(ListingListView view) {
        return new ListingListResponse(view.items().stream()
                .map(item -> new ListingListItemResponse(item.listingId(), item.code(), item.state().name(),
                        item.createdAt(), item.visible(), item.conditionsRead(),
                        item.reasons().stream().map(Enum::name).toList(),
                        item.reasonGroups().stream().map(Enum::name).toList(), item.reconfirmationDue(),
                        item.takedownMarked(), item.agreementEndDateOrNull()))
                .toList(), view.hasMore(), view.nextCursorOrNull());
    }
}
