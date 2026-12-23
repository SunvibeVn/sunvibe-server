package vn.sunvibe.acquisition.core.domain.repository;

import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivity;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Domain repository of the lead history. Insert-only: an activity is never updated or deleted.
 */
public interface OwnerLeadActivityDomainRepository {

    void save(OwnerLeadActivity activity);

    Optional<OwnerLeadActivity> findById(long id);

    /** The history of one lead, oldest first. */
    List<OwnerLeadActivity> findByLeadIdOrderByOccurredAt(OwnerLeadId leadId);

    /**
     * At most {@code limit} rows of one lead, newest first (time, then id), with the number of all its rows. Starts
     * after the row {@code beforeIdOrNull}, or at the newest when it is null; an id that is no row of this lead gives
     * no item, whether another lead has it or none.
     */
    LeadActivitySlice findNewestFirst(OwnerLeadId leadId, Long beforeIdOrNull, int limit);

    /**
     * The latest activity time of each given lead, in one query. A lead without any activity is absent from the map;
     * an empty input returns an empty map without a query.
     */
    Map<String, Instant> findLatestOccurredAt(Collection<String> leadIds);

    /**
     * The time of the latest history entry that moved the lead to the given status (for example the moment it went on
     * hold), or empty when no entry did.
     */
    Optional<Instant> findLatestOccurredAtOfStatus(OwnerLeadId leadId, OwnerLeadStatus toStatus);

    /**
     * Every distinct staff id the lead's history names: actors and previous and new assignees, in one query
     * (survey-checklist spec A-25).
     */
    Set<String> findStaffIds(OwnerLeadId leadId);

    /** Every user named as an assignee on the History of each lead; a lead with none is absent (property-create intake spec 4.3). */
    Map<String, Set<String>> findAssigneeIds(Collection<String> leadIds);

    /**
     * The entries of every lead that can be new work for staff (a lead sent, given to a person or its survey sent for
     * review), later than {@code after} and not later than {@code upTo}, by time, then id. At most {@code limit}, and then
     * every further one with the time of the last, so the caller can go on after that time without losing one
     * (acquisition-owner-lead-queue-ui DS-27).
     */
    List<OwnerLeadActivity> findNewWork(Instant after, Instant upTo, int limit);
}
