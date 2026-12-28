package vn.sunvibe.property.core.infrastructure.persistence.repository.intake;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.OwnerWithdrawalEntity;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Spring Data access to the withdrawals of one home, used by its adapter only. */
@Repository
public interface OwnerWithdrawalJpaRepository extends JpaRepository<OwnerWithdrawalEntity, Long> {

    List<OwnerWithdrawalEntity> findByLeadIdOrderByRecordedAtDescIdDesc(String leadId, Limit limit);

    long countByLeadId(String leadId);

    @Query("select max(w.recordedAt) from OwnerWithdrawalEntity w where w.leadId = :leadId")
    Optional<Instant> findLatestRecordedAt(@Param("leadId") String leadId);

    @Query("select w.leadId as leadId, max(w.recordedAt) as latestAt from OwnerWithdrawalEntity w where w.leadId in :leadIds"
            + " group by w.leadId")
    List<LeadTimeRow> findLatestRecordedAtOf(@Param("leadIds") Collection<String> leadIds);

    /** The latest time of something on a lead, of a read about several leads. */
    interface LeadTimeRow {

        String getLeadId();

        Instant getLatestAt();
    }
}
