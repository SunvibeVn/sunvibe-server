package vn.sunvibe.listing.core.presentation.converter;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.query.EarlierListingsView;
import vn.sunvibe.listing.core.application.query.TakedownMarksView;
import vn.sunvibe.listing.core.presentation.dto.response.ListingEarlierArchiveResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingEarlierListingResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingEarlierListingsResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingEarlierTakedownResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingTakedownMarkResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingTakedownMarksResponse;

/**
 * The takedown reads into their answers (listing-publish E06-S9 spec sections 4.3, 4.4): a pure function of its
 * arguments; the codes by name, a null as null.
 */
@Component
public class ListingTakedownConverter {

    public ListingTakedownMarksResponse toResponse(TakedownMarksView view) {
        return new ListingTakedownMarksResponse(view.count(), view.detailsShown(), view.marks().stream()
                .map(mark -> new ListingTakedownMarkResponse(mark.listingCode(), mark.reasonGroup().name(), mark.note(),
                        mark.takenDownAt(), mark.takenDownByNameOrNull()))
                .toList());
    }

    public ListingEarlierListingsResponse toResponse(EarlierListingsView view) {
        return new ListingEarlierListingsResponse(view.earlier().stream().map(ListingTakedownConverter::entryOf).toList(),
                view.hasMoreEarlier(), view.otherUnits().stream().map(ListingTakedownConverter::entryOf).toList(),
                view.hasMoreOtherUnits());
    }

    private static ListingEarlierListingResponse entryOf(EarlierListingsView.Entry entry) {
        EarlierListingsView.Archive archive = entry.archiveOrNull();
        return new ListingEarlierListingResponse(entry.code(), entry.unitCodeOrNull(), entry.state().name(),
                archive == null ? null : new ListingEarlierArchiveResponse(
                        archive.reasonGroupOrNull() == null ? null : archive.reasonGroupOrNull().name(),
                        archive.archivedAtOrNull()),
                entry.takedowns().stream()
                        .map(takedown -> new ListingEarlierTakedownResponse(takedown.reasonGroup().name(),
                                takedown.note(), takedown.takenDownAt(), takedown.takenDownByNameOrNull(),
                                takedown.reinstated(), takedown.markHandled()))
                        .toList(),
                entry.moreTakedowns());
    }
}
