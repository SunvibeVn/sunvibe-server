package vn.sunvibe.listing.core.application.service;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.shared.external.survey.VisitDatePort;
import vn.sunvibe.listing.core.domain.model.listing.ListingConditions;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Composes the KT-1 date of a listing (listing-detail E07-S3 spec E07S3-D7): the latest visit date survey answers among
 * the usable source revisions of the listing's unit (E07S3-D5), or none. It reads survey through {@link VisitDatePort} in
 * its caller's transaction (no {@code @Transactional} of its own), each distinct id once, one call per
 * {@link VisitDatePort#MAX_REVISIONS} of them, and no call when the entries hold no id. A failure of the port propagates
 * (E07S3-D8). Nothing of what it reads is logged.
 */
@Component
public class VisitDateAssembler {

    private final VisitDatePort visitDates;

    public VisitDateAssembler(VisitDatePort visitDates) {
        this.visitDates = visitDates;
    }

    /** The latest date of the entry's usable sources; null when it has none or survey dates none of them. */
    public LocalDate visitedOnOrNull(ListingConditions entry) {
        return latestOrNull(entry, datesOf(List.copyOf(new LinkedHashSet<>(entry.usableSourceIds()))));
    }

    /**
     * The latest date of each given entry, keyed by its listing id; an entry with no date is left out, and no other
     * listing is answered.
     */
    public Map<String, LocalDate> visitedOn(Collection<ListingConditions> entries) {
        Set<String> ids = new LinkedHashSet<>();
        entries.forEach(entry -> ids.addAll(entry.usableSourceIds()));
        Map<String, LocalDate> dates = datesOf(List.copyOf(ids));
        Map<String, LocalDate> byListing = new HashMap<>();
        for (ListingConditions entry : entries) {
            LocalDate latest = latestOrNull(entry, dates);
            if (latest != null) {
                byListing.put(entry.listingId(), latest);
            }
        }
        return Map.copyOf(byListing);
    }

    /** The dates survey answers for the ids, one call per chunk of the port's bound; none for no id. */
    private Map<String, LocalDate> datesOf(List<String> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<String, LocalDate> dates = new HashMap<>();
        int from = 0;
        do {
            int to = Math.min(from + VisitDatePort.MAX_REVISIONS, ids.size());
            dates.putAll(visitDates.visitDates(ids.subList(from, to)));
            from = to;
        } while (from < ids.size());
        return dates;
    }

    private static LocalDate latestOrNull(ListingConditions entry, Map<String, LocalDate> dates) {
        return entry.usableSourceIds().stream()
                .map(dates::get)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(null);
    }
}
