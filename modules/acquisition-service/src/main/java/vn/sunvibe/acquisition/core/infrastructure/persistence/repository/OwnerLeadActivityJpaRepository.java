package vn.sunvibe.acquisition.core.infrastructure.persistence.repository;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.OwnerLeadActivityEntity;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Spring Data JPA Repository Interface - used by OwnerLeadActivityRepositoryAdapter
 * (implementation of OwnerLeadActivityDomainRepository).
 */
@Repository
public interface OwnerLeadActivityJpaRepository extends JpaRepository<OwnerLeadActivityEntity, Long> {

    // The Snowflake id grows with time, so it orders activities of the same instant
    List<OwnerLeadActivityEntity> findByLeadIdOrderByOccurredAtAscIdAsc(String leadId);

    // The newest rows and the number of all rows in one statement: a row committed between two statements would be
    // counted and not shown, so every row number the page derives from the count would be off by one
    @Query("select a as activity, (select count(b) from OwnerLeadActivityEntity b where b.leadId = :leadId) as total"
            + " from OwnerLeadActivityEntity a where a.leadId = :leadId"
            + " order by a.occurredAt desc, a.id desc")
    List<CountedActivity> findNewest(@Param("leadId") String leadId, Limit limit);

    /**
     * Same, only the rows after the one with this time and id. The first condition alone bounds the range of the
     * (lead_id, occurred_at) index; the second one splits the rows of that very time.
     */
    @Query("select a as activity, (select count(b) from OwnerLeadActivityEntity b where b.leadId = :leadId) as total"
            + " from OwnerLeadActivityEntity a where a.leadId = :leadId and a.occurredAt <= :occurredAt"
            + " and (a.occurredAt < :occurredAt or a.id < :id)"
            + " order by a.occurredAt desc, a.id desc")
    List<CountedActivity> findNewestAfterRow(@Param("leadId") String leadId, @Param("occurredAt") Instant occurredAt,
                                             @Param("id") Long id, Limit limit);

    Optional<OwnerLeadActivityEntity> findByIdAndLeadId(Long id, String leadId);

    long countByLeadId(String leadId);

    /** One row per lead that has activities: the lead id and its largest occurredAt. */
    @Query("select a.leadId as leadId, max(a.occurredAt) as latest from OwnerLeadActivityEntity a"
            + " where a.leadId in :leadIds group by a.leadId")
    List<LatestActivity> findLatestOccurredAtPerLead(@Param("leadIds") Collection<String> leadIds);

    /** The largest occurredAt of the lead's entries that moved it to the status, or null when none did. */
    @Query("select max(a.occurredAt) from OwnerLeadActivityEntity a"
            + " where a.leadId = :leadId and a.toStatus = :toStatus")
    Instant findLatestOccurredAtOfStatus(@Param("leadId") String leadId,
                                         @Param("toStatus") OwnerLeadStatus toStatus);

    /** The distinct non-null actor and assignee ids of the lead's entries (survey-checklist spec A-25). */
    @Query(value = "select actor_user_id from owner_lead_activities where lead_id = :leadId"
            + " and actor_user_id is not null"
            + " union select from_assignee_id from owner_lead_activities where lead_id = :leadId"
            + " and from_assignee_id is not null"
            + " union select to_assignee_id from owner_lead_activities where lead_id = :leadId"
            + " and to_assignee_id is not null", nativeQuery = true)
    List<String> findStaffIds(@Param("leadId") String leadId);

    /** The lead and assignee ids of the entries that moved an assignee (property-create intake spec 4.3). */
    @Query("select a.leadId as leadId, a.fromAssigneeId as fromAssigneeId, a.toAssigneeId as toAssigneeId"
            + " from OwnerLeadActivityEntity a where a.leadId in :leadIds"
            + " and (a.fromAssigneeId is not null or a.toAssigneeId is not null)")
    List<AssigneeMove> findAssigneeMoves(@Param("leadIds") Collection<String> leadIds);

    interface AssigneeMove {
        String getLeadId();

        String getFromAssigneeId();

        String getToAssigneeId();
    }

    /** A row and the number of rows of its lead. */
    interface CountedActivity {
        OwnerLeadActivityEntity getActivity();

        long getTotal();
    }

    interface LatestActivity {
        String getLeadId();

        Instant getLatest();
    }
}
