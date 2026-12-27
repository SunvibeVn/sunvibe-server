package vn.sunvibe.acquisition.core.domain.repository;

import vn.sunvibe.acquisition.core.domain.model.territory.SaleTerritoryChange;

/**
 * Domain repository of the ward assignment changes. Insert-only: a change is never updated or deleted.
 */
public interface SaleTerritoryChangeDomainRepository {

    void save(SaleTerritoryChange change);
}
