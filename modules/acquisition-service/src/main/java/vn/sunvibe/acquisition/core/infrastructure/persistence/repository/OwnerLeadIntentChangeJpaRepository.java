package vn.sunvibe.acquisition.core.infrastructure.persistence.repository;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.OwnerLeadIntentChangeEntity;

import java.util.List;

/**
 * Spring Data JPA Repository Interface - used by OwnerLeadIntentChangeRepositoryAdapter
 * (implementation of OwnerLeadIntentChangeDomainRepository).
 */
@Repository
public interface OwnerLeadIntentChangeJpaRepository extends JpaRepository<OwnerLeadIntentChangeEntity, Long> {

    // Rows and number in one statement: a change committed between two would be counted and not shown
    @Query("select c as change, (select count(b) from OwnerLeadIntentChangeEntity b where b.leadId = :leadId) as total"
            + " from OwnerLeadIntentChangeEntity c where c.leadId = :leadId"
            + " order by c.newIntentCycle desc, c.id desc")
    List<CountedIntentChange> findNewest(@Param("leadId") String leadId, Limit limit);

    List<OwnerLeadIntentChangeEntity> findByLeadIdAndNewIntentCycleLessThanOrderByNewIntentCycleDescIdDesc(
            String leadId, int beforeCycle, Limit limit);

    /** A row and the number of rows of its lead. */
    interface CountedIntentChange {
        OwnerLeadIntentChangeEntity getChange();

        long getTotal();
    }
}
