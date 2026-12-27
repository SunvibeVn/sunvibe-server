package vn.sunvibe.listing.core.presentation.converter;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.query.ListingSitemapView;
import vn.sunvibe.listing.core.presentation.dto.response.ListingSitemapEntriesResponse;
import vn.sunvibe.listing.core.presentation.dto.response.ListingSitemapEntryResponse;

/** The sitemap feed's view to its DTO (listing-detail E07-S4 spec 4.1), in the view's order. */
@Component
public class ListingSitemapResponseConverter {

    public ListingSitemapEntriesResponse toResponse(ListingSitemapView view) {
        return new ListingSitemapEntriesResponse(view.entries().stream()
                .map(entry -> new ListingSitemapEntryResponse(entry.code(), entry.urlWords(), entry.lastChangedAt(),
                        entry.provinceCodeOrNull(), entry.wardCodeOrNull()))
                .toList(), view.nextAfterOrNull());
    }
}
