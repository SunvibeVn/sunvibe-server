package vn.sunvibe.listing.core.domain.repository;

import vn.sunvibe.listing.core.domain.model.listing.PublicListOrder;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * The place and rent filters and the order the public list's candidate statement adds (listing-search E07-S8 spec 5.1,
 * 5.3, E07S8-D8, D9; E07-S9 spec 5.1, E07S9-D1). The province, the wards and the rent bounds combine with AND, the wards
 * among themselves with OR (listing-search BR-3); a publication without a place never matches a place filter
 * (listing-search BR-2). A lower rent above the upper one is allowed and matches nothing.
 *
 * @param provinceCodeOrNull only publications of that province, or every place
 * @param wardCodes          only publications in one of those wards, each kept once in its first order, at most
 *                           {@link #MAX_WARDS}; empty for every ward
 * @param rentFromOrNull     only publications whose monthly rent (VND, no fee and no deposit) is at least it, or no
 *                           lower bound
 * @param rentToOrNull       only publications whose monthly rent is at most it, or no upper bound
 * @param order              one of the three orders of listing-search BR-4
 */
public record PublicListCriteria(String provinceCodeOrNull, List<String> wardCodes, Long rentFromOrNull,
                                 Long rentToOrNull, PublicListOrder order) {

    /** listing-search BR-6: at most ten wards apply. */
    public static final int MAX_WARDS = 10;

    /** No filter, the default order: the list of E07-S13. */
    public static final PublicListCriteria NONE =
            new PublicListCriteria(null, List.of(), null, null, PublicListOrder.LATEST_CONFIRMED);

    public PublicListCriteria {
        Objects.requireNonNull(wardCodes, "the ward list of the criteria");
        Objects.requireNonNull(order, "the order of the criteria");
        wardCodes = List.copyOf(new LinkedHashSet<>(wardCodes));
        if (wardCodes.size() > MAX_WARDS) {
            throw new IllegalArgumentException("the public list filters by at most " + MAX_WARDS + " wards");
        }
        if ((rentFromOrNull != null && rentFromOrNull < 0) || (rentToOrNull != null && rentToOrNull < 0)) {
            throw new IllegalArgumentException("a rent bound of the public list is counted from 0");
        }
    }
}
