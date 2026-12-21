package vn.sunvibe.survey.core.application.service.media;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.survey.core.application.usecase.media.SurveyPhotoContentUseCase;
import vn.sunvibe.survey.core.domain.repository.media.SurveyPhotoContentRepository;

import java.util.regex.Pattern;

/** Use Case Implementation - survey's yes or no for a file's hash (listing-publish E06-S12 spec 5.7). */
@Service
public class SurveyPhotoContentService implements SurveyPhotoContentUseCase {

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    private final SurveyPhotoContentRepository photoContent;

    public SurveyPhotoContentService(SurveyPhotoContentRepository photoContent) {
        this.photoContent = photoContent;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public boolean existsWithContent(String sha256) {
        if (sha256 == null || !SHA256.matcher(sha256).matches()) {
            throw new IllegalArgumentException("A SHA-256 is 64 lower-case hex characters.");
        }
        return photoContent.existsWithContent(sha256);
    }
}
