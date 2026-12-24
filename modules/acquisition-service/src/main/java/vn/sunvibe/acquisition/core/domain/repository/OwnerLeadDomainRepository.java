package vn.sunvibe.acquisition.core.domain.repository;

import vn.sunvibe.acquisition.core.domain.model.lead.LeadCycle;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLead;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadIntent;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Domain repository of the OwnerLead aggregate.
 */
public interface OwnerLeadDomainRepository {

    /**
     * Insert a new lead (version null) or update an existing one. An existing lead whose version is no longer the
     * stored one is refused with an optimistic locking failure. On success the lead carries the saved version
     * ({@link OwnerLead#markPersisted}): 0 after an insert, one more after an update.
     */
    void save(OwnerLead lead);

    Optional<OwnerLead> findById(OwnerLeadId id);

    /**
     * The lead read with a {@code FOR SHARE} row lock held until the caller's transaction ends (survey-checklist spec
     * 5.3, A-5): lead commands, which update the row, wait for it, while other share-locking readers do not. The lead
     * row is never updated by it. Only inside a transaction.
     */
    Optional<OwnerLead> findByIdForShare(OwnerLeadId id);

    /**
     * The same as {@link #findByIdForShare} for a lead assigned to this person. The assignee is part of the locking
     * query, so a lead of someone else is neither locked nor waited for; one that a running command takes away from
     * them is waited for and then not found. Only inside a transaction.
     */
    Optional<OwnerLead> findAssignedByIdForShare(OwnerLeadId id, String assigneeUserId);

    /**
     * The lead read with a {@code FOR NO KEY UPDATE} row lock held until the caller's transaction ends
     * (survey-checklist submission spec 5.2, 5.4): a native query, because JPA's write lock takes {@code FOR UPDATE},
     * which blocks the key-share locks of concurrent activity inserts. It must be the first load of the row in its
     * persistence context. Only inside a transaction.
     */
    Optional<OwnerLead> findByIdForUpdate(OwnerLeadId id);

    /**
     * The same as {@link #findByIdForUpdate} for a lead assigned to this person, filtered like
     * {@link #findAssignedByIdForShare}: a lead of someone else is neither locked nor waited for; one that a running
     * command takes away from them is waited for and then not found. Only inside a transaction.
     */
    Optional<OwnerLead> findAssignedByIdForUpdate(OwnerLeadId id, String assigneeUserId);

    /**
     * The lead and intent cycle of every lead of this assignee in these statuses, without loading the leads.
     */
    List<LeadCycle> findCycles(Collection<OwnerLeadStatus> statuses, String assigneeUserId);

    /**
     * The lead and intent cycle of those of these leads that are in one of the statuses and, when an assignee is given,
     * theirs (survey-checklist submission plan PD-4), in no particular order, without loading the leads.
     */
    List<LeadCycle> findCyclesOf(Collection<OwnerLeadId> ids, Collection<OwnerLeadStatus> statuses,
                                 Optional<String> assigneeUserId);

    /** Whether a lead with this id exists, whoever may see it. */
    boolean existsById(OwnerLeadId id);

    /**
     * Whether any lead names this lead in {@code duplicate_of_lead_id}, whoever may see it (acquisition-owner-lead-queue
     * C-17, SV-003). Loads no lead. A fresh statement, so inside a transaction that holds this lead's row lock it sees
     * every link committed before the lock was granted.
     */
    boolean hasDuplicates(OwnerLeadId id);

    /** The leads with these ids, in one query, in no particular order; unknown ids are skipped. */
    List<OwnerLead> findAllById(Collection<OwnerLeadId> ids);

    boolean existsByRequestCode(String requestCode);

    /**
     * The newest lead submitted with this phone, intent, ward and address key, created at or after the given time: a
     * repeated submission (acquisition-owner-intake BR-10). The intent is the one the owner sent, whatever staff changed
     * it to since.
     */
    Optional<OwnerLead> findRecentSameSubmission(String phoneNormalized, OwnerLeadIntent intent, String wardCode,
                                                 String addressKey, Instant createdAtOrAfter);

    /**
     * Ids of the leads of this phone that are still open ({@link OwnerLeadStatus#isOpen()}), without loading the
     * leads: the possible duplicates of a new submission (acquisition-owner-intake US-4).
     */
    List<OwnerLeadId> findOpenIdsByPhone(String phoneNormalized);

    /**
     * One page of the leads that match the criteria: first those overdue at {@code criteria.overdueAsOf()}, the longest
     * overdue first, then all others by created time, newest first; ties by id descending
     * (acquisition-owner-lead-queue-ui DS-D7). The page is zero-based; the result carries the number of matching leads
     * over all pages.
     */
    PageResult<OwnerLead> search(LeadSearchCriteria criteria, int page, int size);
}
