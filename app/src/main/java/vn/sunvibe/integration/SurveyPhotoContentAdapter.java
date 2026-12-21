package vn.sunvibe.integration;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.shared.external.survey.SurveyPhotoContentPort;
import vn.sunvibe.survey.core.application.usecase.media.SurveyPhotoContentUseCase;

/**
 * Cross-module composition (ADR-009; ADR-013 decision 1; listing-publish E06-S12 spec 5.7): answers listing's question
 * whether a file is a survey photo with survey-service's published, viewer-less {@link SurveyPhotoContentUseCase}. It
 * forwards the call, joins the caller's transaction and logs nothing.
 */
@Component
@RequiredArgsConstructor
public class SurveyPhotoContentAdapter implements SurveyPhotoContentPort {

    private final SurveyPhotoContentUseCase surveyPhotos;

    @Override
    public boolean isSurveyPhoto(String sha256) {
        return surveyPhotos.existsWithContent(sha256);
    }
}
