package vn.sunvibe.listing.core.domain.repository;

import vn.sunvibe.listing.core.domain.model.listing.PublicListOrder;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * The place filters and the order the public list's candidate statement adds (listing-search E07-S8 spec 5.1, 5.3;
 * E07S8-D8, D9). The province and the wards combine with AND, the wards among themselves with OR (listing-search BR-3);
 * a publication without a place never matches a place filter (listing-search BR-2).
 *
 * @param provinceCodeOrNull only publications of that province, or every place
 * @param wardCodes          only publications in one of those wards, each kept once in its first order, at most
 *                           {@link #MAX_WARDS}; empty for every ward
 * @param order              one of the three orders of listing-search BR-4
 */
public record PublicListCriteria(String provinceCodeOrNull, List<String> wardCodes, PublicListOrder order) {

    /** listing-search BR-6: at most ten wards apply. */
    public static final int MAX_WARDS = 10;

    /** No place filter, the default order: the list of E07-S13. */
    public static final PublicListCriteria NONE =
            new PublicListCriteria(null, List.of(), PublicListOrder.LATEST_CONFIRMED);

    public PublicListCriteria {
        Objects.requireNonNull(wardCodes, "the ward list of the criteria");
        Objects.requireNonNull(order, "the order of the criteria");
        wardCodes = List.copyOf(new LinkedHashSet<>(wardCodes));
        if (wardCodes.size() > MAX_WARDS) {
            throw new IllegalArgumentException("the public list filters by at most " + MAX_WARDS + " wards");
        }
    }
}
