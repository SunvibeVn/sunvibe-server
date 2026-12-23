package vn.sunvibe.survey.core.infrastructure.persistence.entity;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.appointment.SurveyAppointmentEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.appointment.SurveyAppointmentEventEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.appointment.SurveyAppointmentRevisionEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.appointment.SurveyResumptionEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.checklist.SurveyChecklistDecisionEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.checklist.SurveyChecklistEvidenceEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.checklist.SurveyChecklistEvidenceRejectionEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.checklist.SurveyChecklistGroupEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.checklist.SurveyChecklistRequalificationEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.checklist.SurveyChecklistSaveEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.checklist.SurveyChecklistSubmissionEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.checklist.SurveyChecklistTakeoverEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.media.SurveyMediaEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.media.SurveyMediaListingRunEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.media.SurveyMediaSelectionEntity;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.media.SurveyMediaVariantEntity;

import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * No {@code toString} prints the private text or the storage keys of a survey entity (survey BR-4). Lombok's generated
 * builder prints every field, so each entity that holds such a field overrides it (SV-157).
 */
class PrivateBuilderTextTest {

    @ParameterizedTest
    @ValueSource(classes = {SurveyChecklistDecisionEntity.class, SurveyChecklistEvidenceRejectionEntity.class,
            SurveyChecklistRequalificationEntity.class, SurveyMediaEntity.class, SurveyMediaListingRunEntity.class,
            SurveyMediaSelectionEntity.class, SurveyMediaVariantEntity.class, SurveyAppointmentEntity.class,
            SurveyAppointmentEventEntity.class, SurveyAppointmentRevisionEntity.class, SurveyResumptionEntity.class,
            SurveyChecklistGroupEntity.class, SurveyChecklistSaveEntity.class, SurveyChecklistTakeoverEntity.class,
            SurveyChecklistSubmissionEntity.class, SurveyChecklistEvidenceEntity.class})
    void builder_printsNoField(Class<?> entity) throws Exception {
        String printed = entity.getMethod("builder").invoke(null).toString();

        assertFalse(printed.contains("="), printed);
    }
}
