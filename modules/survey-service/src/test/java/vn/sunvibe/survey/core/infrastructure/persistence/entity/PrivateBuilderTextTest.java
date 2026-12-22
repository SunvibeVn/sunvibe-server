package vn.sunvibe.survey.core.infrastructure.persistence.entity;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.checklist.SurveyChecklistDecisionEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.checklist.SurveyChecklistEvidenceRejectionEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.checklist.SurveyChecklistRequalificationEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.media.SurveyMediaEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.media.SurveyMediaListingRunEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.media.SurveyMediaSelectionEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.media.SurveyMediaVariantEntity;

import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The entities with private text or storage keys promise that no {@code toString} prints them (survey BR-4). Lombok's
 * generated builder prints every field, so each of them overrides it (SV-157).
 */
class PrivateBuilderTextTest {

    @ParameterizedTest
    @ValueSource(classes = {SurveyChecklistDecisionEntity.class, SurveyChecklistEvidenceRejectionEntity.class,
            SurveyChecklistRequalificationEntity.class, SurveyMediaEntity.class, SurveyMediaListingRunEntity.class,
            SurveyMediaSelectionEntity.class, SurveyMediaVariantEntity.class})
    void builder_printsNoField(Class<?> entity) throws Exception {
        String printed = entity.getMethod("builder").invoke(null).toString();

        assertFalse(printed.contains("="), printed);
    }
}
