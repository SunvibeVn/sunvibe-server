package vn.sunvibe.survey.core.application.service.checklist;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.survey.core.application.usecase.checklist.SourceVisitorsUseCase;
import vn.sunvibe.survey.core.application.usecase.checklist.SourceVisitorsView;
import vn.sunvibe.survey.core.domain.model.checklist.SurveyChecklistId;
import vn.sunvibe.survey.core.domain.repository.checklist.SourceVisitorsRepository;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Use Case Implementation - the visitors of submitted revisions (property-create paper-owner spec 5.2, 7.5). */
@Service
public class SourceVisitorsService implements SourceVisitorsUseCase {

    private final SourceVisitorsRepository submissions;

    public SourceVisitorsService(SourceVisitorsRepository submissions) {
        this.submissions = submissions;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<String, SourceVisitorsView> visitors(Collection<String> revisionIds) {
        List<String> distinct = revisionIds.stream().distinct().toList();
        if (distinct.size() > MAX_REVISIONS) {
            throw new IllegalArgumentException("At most " + MAX_REVISIONS + " revisions are read at once.");
        }
        if (distinct.isEmpty()) {
            return Map.of();
        }
        Map<String, SourceVisitorsView> visitors = new HashMap<>();
        submissions.findVisitors(distinct.stream().map(SurveyChecklistId::of).toList())
                .forEach(row -> visitors.put(row.revisionId().getValue(),
                        new SourceVisitorsView(row.performedBy(), row.recordedBy())));
        return Map.copyOf(visitors);
    }
}
