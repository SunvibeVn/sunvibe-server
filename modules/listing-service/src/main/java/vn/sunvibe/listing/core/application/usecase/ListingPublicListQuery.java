package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.domain.model.listing.PublicListOrder;

import java.util.List;
import java.util.Objects;

/**
 * One page of the public list, filtered by place and by monthly rent, in one of three orders (listing-search E07-S8 spec
 * 4.1, 5.1, E07S8-D7, D8; E07-S9 spec 4.1, 5.1, E07S9-D1). The edge checks each value's form before this record is built;
 * an unknown code matches nothing, and neither does a lower rent above the upper one.
 *
 * @param page               1 to 50
 * @param provinceCodeOrNull only listings of that province, or every place
 * @param wardCodes          only listings in one of those wards (at most ten once each), empty for every ward
 * @param rentFromOrNull     only listings whose published monthly rent (VND) is at least it, or no lower bound
 * @param rentToOrNull       only listings whose published monthly rent (VND) is at most it, or no upper bound
 * @param order              one of the three orders of listing-search BR-4
 */
public record ListingPublicListQuery(int page, String provinceCodeOrNull, List<String> wardCodes,
                                     Long rentFromOrNull, Long rentToOrNull, PublicListOrder order) {

    public ListingPublicListQuery {
        wardCodes = List.copyOf(wardCodes);
        Objects.requireNonNull(order, "the order of the public list");
        if ((rentFromOrNull != null && rentFromOrNull < 0) || (rentToOrNull != null && rentToOrNull < 0)) {
            throw new IllegalArgumentException("a rent bound of the public list is counted from 0");
        }
    }

    /** That page without a filter, in the default order: the read of the home block (E07-S13). */
    public static ListingPublicListQuery unfiltered(int page) {
        return new ListingPublicListQuery(page, null, List.of(), null, null, PublicListOrder.LATEST_CONFIRMED);
    }
}
