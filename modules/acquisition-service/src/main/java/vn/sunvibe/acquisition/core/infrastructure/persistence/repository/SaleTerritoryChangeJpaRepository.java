package vn.sunvibe.acquisition.core.infrastructure.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.SaleTerritoryChangeEntity;

/**
 * Spring Data JPA Repository Interface - used by SaleTerritoryChangeRepositoryAdapter
 * (implementation of SaleTerritoryChangeDomainRepository).
 */
@Repository
public interface SaleTerritoryChangeJpaRepository extends JpaRepository<SaleTerritoryChangeEntity, Long> {
}
