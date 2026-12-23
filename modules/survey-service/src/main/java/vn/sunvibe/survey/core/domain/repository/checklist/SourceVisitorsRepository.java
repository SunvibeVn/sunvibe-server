package vn.sunvibe.survey.core.domain.repository.checklist;

import vn.sunvibe.survey.core.domain.model.checklist.SurveyChecklistId;

import java.util.Collection;
import java.util.List;

/**
 * The submissions the visitors of a revision are read from (property-create paper-owner spec 7.5): one statement for the
 * whole set, none for an empty input.
 */
public interface SourceVisitorsRepository {

    /** One row for each of these revisions that was submitted, whatever its checklist became since; none for another id. */
    List<SourceVisitorsRow> findVisitors(Collection<SurveyChecklistId> ids);
}
