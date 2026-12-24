package vn.sunvibe.survey.core.domain.repository.checklist;

import vn.sunvibe.survey.core.domain.model.checklist.SurveyChecklistId;

/** One submitted revision with the user who made its visit and the one who recorded it. */
public record SourceVisitorsRow(SurveyChecklistId revisionId, String performedBy, String recordedBy) {
}
