package vn.sunvibe.survey.core.domain.repository.checklist;

import vn.sunvibe.survey.core.domain.model.checklist.SurveyChecklistId;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;

/**
 * The rows read 3 of ADR-012 decision 2 is read from (listing-detail E07-S3 spec E07S3-D6): one statement for the whole
 * set, none for an empty input.
 */
public interface SurveyVisitDateRepository {

    /**
     * The visit arrival of each given checklist whose status is PASSED and that is not marked for requalification
     * ({@code requalified_at} null); no entry for any other id.
     */
    Map<SurveyChecklistId, Instant> findArrivalsOfPassed(Collection<SurveyChecklistId> ids);
}
