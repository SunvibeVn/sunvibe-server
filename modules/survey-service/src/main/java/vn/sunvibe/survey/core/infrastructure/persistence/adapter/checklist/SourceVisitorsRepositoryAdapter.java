package vn.sunvibe.survey.core.infrastructure.persistence.adapter.checklist;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vn.sunvibe.survey.core.domain.model.checklist.SurveyChecklistId;
import vn.sunvibe.survey.core.domain.repository.checklist.SourceVisitorsRepository;
import vn.sunvibe.survey.core.domain.repository.checklist.SourceVisitorsRow;
import vn.sunvibe.survey.core.infrastructure.persistence.repository.checklist.SurveyChecklistSubmissionJpaRepository;

import java.util.Collection;
import java.util.List;

/** Adapter - the visitors of submitted revisions, from the submission alone (property-create paper-owner spec 7.5). */
@Service
@RequiredArgsConstructor
public class SourceVisitorsRepositoryAdapter implements SourceVisitorsRepository {

    private final SurveyChecklistSubmissionJpaRepository submissions;

    @Override
    public List<SourceVisitorsRow> findVisitors(Collection<SurveyChecklistId> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return submissions.findVisitors(ids.stream().map(SurveyChecklistId::getValue).distinct().toList()).stream()
                .map(row -> new SourceVisitorsRow(SurveyChecklistId.of(row.getChecklistId()), row.getVisitPerformedBy(),
                        row.getVisitRecordedBy()))
                .toList();
    }
}
