package vn.sunvibe.acquisition.core.infrastructure.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.OwnerLeadAccessLogEntity;

/**
 * Spring Data JPA Repository Interface - used by OwnerLeadAccessLogRepositoryAdapter
 * (implementation of OwnerLeadAccessLogDomainRepository).
 */
@Repository
public interface OwnerLeadAccessLogJpaRepository extends JpaRepository<OwnerLeadAccessLogEntity, Long> {
}
