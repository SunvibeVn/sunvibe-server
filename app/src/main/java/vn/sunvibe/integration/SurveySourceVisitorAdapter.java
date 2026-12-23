package vn.sunvibe.integration;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorPort;
import vn.sunvibe.survey.core.application.usecase.checklist.SourceVisitorsUseCase;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Cross-module composition (property-create paper-owner spec 7.5, ADR-009): answers property-service's question who made
 * and who recorded a survey visit with survey-service's published, viewer-less {@link SourceVisitorsUseCase}. A revision
 * without an answer stays absent; a failure passes through. It joins the caller's transaction.
 */
@Component
@RequiredArgsConstructor
public class SurveySourceVisitorAdapter implements SourceVisitorPort {

    private final SourceVisitorsUseCase visitors;

    @Override
    public Map<String, SourceVisitorFacts> visitors(Set<String> revisionIds) {
        Map<String, SourceVisitorFacts> facts = new HashMap<>();
        visitors.visitors(revisionIds).forEach((revisionId, view) ->
                facts.put(revisionId, new SourceVisitorFacts(view.performedBy(), view.recordedBy())));
        return Map.copyOf(facts);
    }
}
