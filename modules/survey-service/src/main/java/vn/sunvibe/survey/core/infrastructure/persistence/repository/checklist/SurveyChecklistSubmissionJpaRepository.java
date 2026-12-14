package vn.sunvibe.survey.core.infrastructure.persistence.repository.checklist;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.sunvibe.survey.core.domain.model.checklist.ChecklistStatus;
import vn.sunvibe.survey.core.infrastructure.persistence.entity.checklist.SurveyChecklistSubmissionEntity;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

@Repository
public interface SurveyChecklistSubmissionJpaRepository extends JpaRepository<SurveyChecklistSubmissionEntity, String> {

    /**
     * The visit arrival of each given checklist with this status and no requalification mark, in one statement
     * (read 3 of ADR-012 decision 2; listing-detail E07-S3 spec E07S3-D6).
     */
    @Query("select s.checklistId as checklistId, s.visitArrivedAt as visitArrivedAt"
            + " from SurveyChecklistSubmissionEntity s, SurveyChecklistEntity c"
            + " where c.id = s.checklistId and s.checklistId in :checklistIds and c.status = :status"
            + " and c.requalifiedAt is null")
    List<PassedArrivalRow> findArrivalsOfPassed(@Param("checklistIds") Collection<String> checklistIds,
                                                @Param("status") ChecklistStatus status);

    /** One answered checklist of {@link #findArrivalsOfPassed}. */
    interface PassedArrivalRow {

        String getChecklistId();

        Instant getVisitArrivedAt();
    }
}
