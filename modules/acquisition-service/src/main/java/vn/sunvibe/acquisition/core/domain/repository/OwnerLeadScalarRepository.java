package vn.sunvibe.acquisition.core.domain.repository;

import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;

import java.util.Optional;

/**
 * Single values of a lead, read past the persistence context: no lock, and no entity stays behind that a locked read
 * later in the same transaction would answer from ({@link OwnerLeadDomainRepository#findByIdForUpdate} must be the first
 * load of the row). It knows no viewer: the caller applies the visibility rule.
 */
public interface OwnerLeadScalarRepository {

    /** Empty: no such lead. A lead without an assignee is a row that holds null. */
    Optional<LeadAssigneeRow> findAssignee(OwnerLeadId id);

    /** The stored phone; the column is NOT NULL, so empty means no such lead. Personal data: never logged or printed. */
    Optional<String> findPhone(OwnerLeadId id);
}
