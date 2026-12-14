package vn.sunvibe.survey.core.application.service.checklist;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.survey.core.application.usecase.checklist.SurveyVisitDateUseCase;
import vn.sunvibe.survey.core.domain.model.checklist.SurveyChecklistId;
import vn.sunvibe.survey.core.domain.policy.common.SurveyTimeRules;
import vn.sunvibe.survey.core.domain.repository.checklist.SurveyVisitDateRepository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Use Case Implementation - read 3 of ADR-012 decision 2 (listing-detail E07-S3 spec E07S3-D6). The date is the visit
 * arrival in Vietnam time, as {@link SurveyIntakeSourceService} computes a source's {@code sourceDate}.
 */
@Service
public class SurveyVisitDateService implements SurveyVisitDateUseCase {

    private final SurveyVisitDateRepository arrivals;

    public SurveyVisitDateService(SurveyVisitDateRepository arrivals) {
        this.arrivals = arrivals;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<String, LocalDate> visitDates(Collection<String> revisionIds) {
        List<String> distinct = revisionIds.stream().distinct().toList();
        if (distinct.size() > MAX_REVISIONS) {
            throw new IllegalArgumentException("At most " + MAX_REVISIONS + " revisions are read at once.");
        }
        if (distinct.isEmpty()) {
            return Map.of();
        }
        Map<String, LocalDate> dates = new HashMap<>();
        arrivals.findArrivalsOfPassed(distinct.stream().map(SurveyChecklistId::of).toList())
                .forEach((id, arrivedAt) -> dates.put(id.getValue(), SurveyTimeRules.vietnamDate(arrivedAt)));
        return Map.copyOf(dates);
    }
}
