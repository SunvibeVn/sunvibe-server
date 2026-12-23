package vn.sunvibe.acquisition.core.infrastructure.persistence.repository;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadIntent;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;
import vn.sunvibe.acquisition.core.domain.repository.LeadAssigneeRow;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.OwnerLeadEntity;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Spring Data JPA Repository Interface - used by OwnerLeadRepositoryAdapter
 * (implementation of OwnerLeadDomainRepository).
 */
@Repository
public interface OwnerLeadJpaRepository
        extends JpaRepository<OwnerLeadEntity, String>, JpaSpecificationExecutor<OwnerLeadEntity> {

    boolean existsByRequestCode(String requestCode);

    /** Whether any lead names this one as its original (index idx_owner_leads_duplicate_of). */
    boolean existsByDuplicateOfLeadId(String duplicateOfLeadId);

    /** The lead with a PostgreSQL {@code FOR SHARE} row lock (survey-checklist spec 5.3). */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select l from OwnerLeadEntity l where l.id = :id")
    Optional<OwnerLeadEntity> findForShareById(@Param("id") String id);

    /** The same lock on a lead of this assignee: PostgreSQL neither locks nor waits for a row of someone else. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select l from OwnerLeadEntity l where l.id = :id and l.assignedUserId = :assignedUserId")
    Optional<OwnerLeadEntity> findForShareByIdAndAssignedUserId(@Param("id") String id,
                                                                @Param("assignedUserId") String assignedUserId);

    /**
     * The lead with a PostgreSQL {@code FOR NO KEY UPDATE} row lock (survey-checklist submission spec 5.4): native,
     * because {@code PESSIMISTIC_WRITE} takes {@code FOR UPDATE}, which blocks the key-share locks of activity inserts.
     */
    @Query(value = "select * from owner_leads where id = :id for no key update", nativeQuery = true)
    Optional<OwnerLeadEntity> findForNoKeyUpdateById(@Param("id") String id);

    /** The same lock on a lead of this assignee: PostgreSQL neither locks nor waits for a row of someone else. */
    @Query(value = "select * from owner_leads where id = :id and assigned_user_id = :assignedUserId for no key update",
            nativeQuery = true)
    Optional<OwnerLeadEntity> findForNoKeyUpdateByIdAndAssignedUserId(@Param("id") String id,
                                                                      @Param("assignedUserId") String assignedUserId);

    /**
     * The assignee of a lead without loading it. A row and not the bare column: a lead without an assignee is found and
     * holds null, which an {@code Optional<String>} could not tell from a lead that does not exist.
     */
    @Query("select new vn.sunvibe.acquisition.core.domain.repository.LeadAssigneeRow(l.assignedUserId)"
            + " from OwnerLeadEntity l where l.id = :id")
    Optional<LeadAssigneeRow> findAssigneeRowById(@Param("id") String id);

    /** The phone of a lead without loading it; the column is NOT NULL. */
    @Query("select l.phoneNormalized from OwnerLeadEntity l where l.id = :id")
    Optional<String> findPhoneNormalizedById(@Param("id") String id);

    /** The id and intent cycle of a lead, without loading it (survey-checklist submission plan PD-4). */
    interface CycleRow {
        String getId();

        int getIntentCycle();

        OwnerLeadStatus getStatus();

        String getAssignedUserId();

        String getRequestCode();
    }

    List<CycleRow> findByStatusInAndAssignedUserId(Collection<OwnerLeadStatus> statuses, String assignedUserId);

    /**
     * The rows of these leads in these statuses. Native: the ids and the statuses are one array bind each, so any
     * number of ids is one statement of two parameters.
     */
    @Query(value = """
            select l.id as "id", l.intent_cycle as "intentCycle", l.status as "status",
                   l.assigned_user_id as "assignedUserId", l.request_code as "requestCode"
            from owner_leads l
            where l.id = any(cast(:ids as varchar[])) and l.status = any(cast(:statuses as varchar[]))
            """, nativeQuery = true)
    List<CycleRow> findCyclesByIds(@Param("ids") String[] ids, @Param("statuses") String[] statuses);

    /** The same of one assignee: a query of its own, so that the index on the assignee can serve it. */
    @Query(value = """
            select l.id as "id", l.intent_cycle as "intentCycle", l.status as "status",
                   l.assigned_user_id as "assignedUserId", l.request_code as "requestCode"
            from owner_leads l
            where l.assigned_user_id = :assignedUserId
              and l.id = any(cast(:ids as varchar[])) and l.status = any(cast(:statuses as varchar[]))
            """, nativeQuery = true)
    List<CycleRow> findCyclesByIdsAndAssignedUserId(@Param("ids") String[] ids, @Param("statuses") String[] statuses,
                                                    @Param("assignedUserId") String assignedUserId);

    /**
     * The leads submitted with this phone, intent, ward and address key at or after the given time, newest first. The
     * submitted intent is the lead's own while it was never changed (cycle 1), else the one its first change (cycle 2)
     * started from: that history is insert-only (index idx_owner_lead_intent_changes_lead_id_occurred_at). One
     * statement, so a change that commits meanwhile is seen whole or not at all.
     */
    @Query("""
            select l from OwnerLeadEntity l
            where l.phoneNormalized = :phoneNormalized and l.wardCode = :wardCode and l.addressKey = :addressKey
              and l.createdAt >= :createdAtOrAfter
              and (l.intentCycle = 1 and l.intent = :intent
                   or exists (select c.id from OwnerLeadIntentChangeEntity c
                              where c.leadId = l.id and c.newIntentCycle = 2 and c.fromIntent = :intent))
            order by l.createdAt desc, l.id desc
            """)
    List<OwnerLeadEntity> findBySubmission(@Param("phoneNormalized") String phoneNormalized,
                                           @Param("intent") OwnerLeadIntent intent,
                                           @Param("wardCode") String wardCode,
                                           @Param("addressKey") String addressKey,
                                           @Param("createdAtOrAfter") Instant createdAtOrAfter, Limit limit);

    @Query("select l.id from OwnerLeadEntity l where l.phoneNormalized = :phoneNormalized and l.status in :statuses")
    List<String> findIdsByPhoneNormalizedAndStatusIn(@Param("phoneNormalized") String phoneNormalized,
                                                     @Param("statuses") Collection<OwnerLeadStatus> statuses);
}
