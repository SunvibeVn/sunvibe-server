package vn.sunvibe.integration;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.shared.external.survey.VisitDatePort;
import vn.sunvibe.survey.core.application.usecase.checklist.SurveyVisitDateUseCase;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;

/**
 * Cross-module composition (ADR-009; ADR-012 decision 2, read 3; listing-detail E07-S3 spec E07S3-D7): answers listing's
 * visit date port with survey-service's published, viewer-less {@link SurveyVisitDateUseCase}. It forwards the call and
 * copies the answer, joins the caller's transaction and logs nothing.
 */
@Component
@RequiredArgsConstructor
public class SurveyVisitDateAdapter implements VisitDatePort {

    private final SurveyVisitDateUseCase surveyDates;

    @Override
    public Map<String, LocalDate> visitDates(Collection<String> revisionIds) {
        return Map.copyOf(surveyDates.visitDates(revisionIds));
    }
}
