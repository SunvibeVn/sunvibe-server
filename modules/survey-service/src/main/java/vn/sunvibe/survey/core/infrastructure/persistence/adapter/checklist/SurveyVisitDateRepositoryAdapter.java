package vn.sunvibe.survey.core.infrastructure.persistence.adapter.checklist;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vn.sunvibe.survey.core.domain.model.checklist.ChecklistStatus;
import vn.sunvibe.survey.core.domain.model.checklist.SurveyChecklistId;
import vn.sunvibe.survey.core.domain.repository.checklist.SurveyVisitDateRepository;
import vn.sunvibe.survey.core.infrastructure.persistence.repository.checklist.SurveyChecklistSubmissionJpaRepository;
import vn.sunvibe.survey.core.infrastructure.persistence.repository.checklist.SurveyChecklistSubmissionJpaRepository.PassedArrivalRow;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** Adapter - the one set read of read 3 (ADR-012 decision 2): the submission joined with its checklist. */
@Service
@RequiredArgsConstructor
public class SurveyVisitDateRepositoryAdapter implements SurveyVisitDateRepository {

    private final SurveyChecklistSubmissionJpaRepository submissions;

    @Override
    public Map<SurveyChecklistId, Instant> findArrivalsOfPassed(Collection<SurveyChecklistId> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<SurveyChecklistId, Instant> arrivals = new HashMap<>();
        for (PassedArrivalRow row : submissions.findArrivalsOfPassed(
                ids.stream().map(SurveyChecklistId::getValue).distinct().toList(), ChecklistStatus.PASSED)) {
            arrivals.put(SurveyChecklistId.of(row.getChecklistId()), row.getVisitArrivedAt());
        }
        return arrivals;
    }
}
