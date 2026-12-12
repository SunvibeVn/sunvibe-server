package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.application.shared.external.survey.VisitDatePort;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * survey's read 3 for the service tests (listing-detail E07-S3 spec E07S3-D7): the dates set per revision id, none by
 * default, the port's bound of distinct ids, and each call's ids recorded in order.
 */
public class StubVisitDatePort implements VisitDatePort {

    private final Map<String, LocalDate> dates = new HashMap<>();
    private final List<List<String>> calls = new ArrayList<>();

    public StubVisitDatePort withDate(String revisionId, LocalDate date) {
        dates.put(revisionId, date);
        return this;
    }

    /** Each call's ids, in call order. */
    public List<List<String>> calls() {
        return List.copyOf(calls);
    }

    @Override
    public Map<String, LocalDate> visitDates(Collection<String> revisionIds) {
        calls.add(List.copyOf(revisionIds));
        if (revisionIds.stream().distinct().count() > MAX_REVISIONS) {
            throw new IllegalArgumentException("At most " + MAX_REVISIONS + " revisions are read at once.");
        }
        Map<String, LocalDate> answer = new HashMap<>();
        for (String revisionId : revisionIds) {
            LocalDate date = dates.get(revisionId);
            if (date != null) {
                answer.put(revisionId, date);
            }
        }
        return Map.copyOf(answer);
    }
}
