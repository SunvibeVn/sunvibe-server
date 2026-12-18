package vn.sunvibe.listing.core.presentation.converter;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.query.ListingCodeLookupView;
import vn.sunvibe.listing.core.presentation.dto.response.ListingCodeLookupListingResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingCodeLookupResponse;

/**
 * The code lookup's view into its answer (listing-detail E07-S15b spec 4.5, E07S15b-D20): a pure function of its
 * argument; the codes by name, a null as null.
 */
@Component
public class ListingCodeLookupConverter {

    public ListingCodeLookupResponse toResponse(ListingCodeLookupView view) {
        ListingCodeLookupView.Found found = view.foundOrNull();
        return new ListingCodeLookupResponse(view.outcome().name(), found == null ? null
                : new ListingCodeLookupListingResponse(found.listingId(), found.code(), found.propertyTypeOrNull(),
                        found.wardNameOrNull(), found.wardTypeOrNull(), found.provinceNameOrNull(),
                        found.state().name(), found.visible(), found.conditionsRead(),
                        found.reasons().stream().map(Enum::name).toList(),
                        found.reasonGroups().stream().map(Enum::name).toList(), found.assignedSaleNameOrNull(),
                        found.assignedToViewer()));
    }
}
