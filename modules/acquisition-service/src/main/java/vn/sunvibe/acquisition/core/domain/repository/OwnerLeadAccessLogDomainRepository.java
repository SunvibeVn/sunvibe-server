package vn.sunvibe.acquisition.core.domain.repository;

import vn.sunvibe.acquisition.core.domain.model.log.OwnerLeadAccessLog;

/**
 * Domain repository of the lead access log. Insert-only: a log entry is never updated or deleted.
 */
public interface OwnerLeadAccessLogDomainRepository {

    void save(OwnerLeadAccessLog log);
}
