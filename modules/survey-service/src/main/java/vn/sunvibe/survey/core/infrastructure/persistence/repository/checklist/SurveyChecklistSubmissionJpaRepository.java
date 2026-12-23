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

    /**
     * Who made and who recorded the visit of each of these submissions, in one statement, whatever its checklist's status
     * or mark now (property-create paper-owner spec 5.2, 7.5).
     */
    @Query("select s.checklistId as checklistId, s.visitPerformedBy as visitPerformedBy,"
            + " s.visitRecordedBy as visitRecordedBy"
            + " from SurveyChecklistSubmissionEntity s where s.checklistId in :checklistIds")
    List<VisitorsRow> findVisitors(@Param("checklistIds") Collection<String> checklistIds);

    /** One submission of {@link #findVisitors}. */
    interface VisitorsRow {

        String getChecklistId();

        String getVisitPerformedBy();

        String getVisitRecordedBy();
    }
}
