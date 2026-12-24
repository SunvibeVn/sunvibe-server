package vn.sunvibe.acquisition.core.infrastructure.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.WorkNoticeStateEntity;

import java.util.Optional;

/**
 * Spring Data JPA Repository Interface - used by WorkNoticeStateRepositoryAdapter
 * (implementation of WorkNoticeStateDomainRepository).
 */
@Repository
public interface WorkNoticeStateJpaRepository extends JpaRepository<WorkNoticeStateEntity, Short> {

    /** A run that finds the row locked ends instead of waiting: the other one announces the same work. */
    @Query(value = "select id, covered_until, counted_on, notices, unassigned_notices from owner_lead_work_notice_state"
            + " where id = 1 for update skip locked", nativeQuery = true)
    Optional<WorkNoticeStateEntity> lockUnlessTaken();
}
