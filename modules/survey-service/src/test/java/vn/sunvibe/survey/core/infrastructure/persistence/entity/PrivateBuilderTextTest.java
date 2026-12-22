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
 * The entities whose Javadoc promises that no {@code toString} prints their private text or storage keys (survey BR-4).
 * Lombok's generated builder prints every field, so each of them overrides it (SV-157). The builders of the appointment,
 * group, save, takeover and resumption entities make no such promise and still print theirs.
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
