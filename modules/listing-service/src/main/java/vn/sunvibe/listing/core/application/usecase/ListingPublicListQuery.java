package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.domain.model.listing.PublicListOrder;

import java.util.List;
import java.util.Objects;

/**
 * One page of the public list, filtered by place, in one of three orders (listing-search E07-S8 spec 4.1, 5.1;
 * E07S8-D7, D8). The edge checks each value's form before this record is built; an unknown code matches nothing.
 *
 * @param page               1 to 50
 * @param provinceCodeOrNull only listings of that province, or every place
 * @param wardCodes          only listings in one of those wards (at most ten once each), empty for every ward
 * @param order              one of the three orders of listing-search BR-4
 */
public record ListingPublicListQuery(int page, String provinceCodeOrNull, List<String> wardCodes,
                                     PublicListOrder order) {

    public ListingPublicListQuery {
        wardCodes = List.copyOf(wardCodes);
        Objects.requireNonNull(order, "the order of the public list");
    }

    /** That page without a filter, in the default order: the read of the home block (E07-S13). */
    public static ListingPublicListQuery unfiltered(int page) {
        return new ListingPublicListQuery(page, null, List.of(), PublicListOrder.LATEST_CONFIRMED);
    }
}
