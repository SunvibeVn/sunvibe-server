package vn.sunvibe.acquisition.core.testsupport;

import org.springframework.orm.ObjectOptimisticLockingFailureException;
import vn.sunvibe.acquisition.core.domain.model.lead.LeadCycle;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLead;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadIntent;
import vn.sunvibe.acquisition.core.domain.repository.LeadSearchCriteria;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.PageResult;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Hand-written fake of the lead repository, keyed by lead id. Like the real adapter it keeps its own copy of each
 * lead, gives the version back to the saved aggregate (0 on insert, one more on update) and refuses a stale version
 * with {@link ObjectOptimisticLockingFailureException}. Unlike the database it bumps the version on every update,
 * changed or not.
 */
public class InMemoryOwnerLeadRepository implements OwnerLeadDomainRepository {

    private final Map<OwnerLeadId, OwnerLead> leads = new LinkedHashMap<>();
    private final List<OwnerLeadId> shareLocks = new ArrayList<>();
    private final List<OwnerLeadId> updateLocks = new ArrayList<>();
    private final List<String> lockLog = new ArrayList<>();
    public int saveCount;

    /** The ids each share-locking read asked to lock, in call order. */
    public List<OwnerLeadId> shareLocks() {
        return new ArrayList<>(shareLocks);
    }

    /** The ids each update-locking read asked to lock, in call order. */
    public List<OwnerLeadId> updateLocks() {
        return new ArrayList<>(updateLocks);
    }

    /**
     * Every locking read in call order: {@code "share:" + id} for a {@code FOR SHARE} read, {@code "update:" + id} for
     * a {@code FOR NO KEY UPDATE} read.
     */
    public List<String> lockLog() {
        return new ArrayList<>(lockLog);
    }

    @Override
    public Optional<OwnerLead> findByIdForShare(OwnerLeadId id) {
        shareLocks.add(id);
        lockLog.add("share:" + id.getValue());
        return findById(id);
    }

    /** As the locking query: a lead of someone else is not locked, so it leaves no entry in the lock lists. */
    @Override
    public Optional<OwnerLead> findAssignedByIdForShare(OwnerLeadId id, String assigneeUserId) {
        return findById(id).filter(lead -> assigneeUserId.equals(lead.getAssignedUserId())).map(lead -> {
            shareLocks.add(id);
            lockLog.add("share:" + id.getValue());
            return lead;
        });
    }

    @Override
    public boolean existsById(OwnerLeadId id) {
        return leads.containsKey(id);
    }

    @Override
    public boolean hasDuplicates(OwnerLeadId id) {
        return leads.values().stream().anyMatch(lead -> id.equals(lead.getDuplicateOfLeadId()));
    }

    public List<OwnerLead> all() {
        return leads.values().stream().map(lead -> copy(lead, lead.getVersion())).toList();
    }

    @Override
    public void save(OwnerLead lead) {
        saveCount++;
        OwnerLead stored = leads.get(lead.getId());
        long newVersion;
        if (stored == null) {
            newVersion = 0L;
        } else if (lead.getVersion() == null || !lead.getVersion().equals(stored.getVersion())) {
            throw new ObjectOptimisticLockingFailureException(OwnerLead.class, lead.getId().getValue());
        } else {
            newVersion = stored.getVersion() + 1;
        }
        leads.put(lead.getId(), copy(lead, newVersion));
        lead.markPersisted(newVersion);
    }

    @Override
    public Optional<OwnerLead> findById(OwnerLeadId id) {
        return Optional.ofNullable(leads.get(id)).map(lead -> copy(lead, lead.getVersion()));
    }

    @Override
    public Optional<OwnerLead> findByIdForUpdate(OwnerLeadId id) {
        updateLocks.add(id);
        lockLog.add("update:" + id.getValue());
        return findById(id);
    }

    /** As the locking query: a lead of someone else is not locked, so it leaves no entry in the lock lists. */
    @Override
    public Optional<OwnerLead> findAssignedByIdForUpdate(OwnerLeadId id, String assigneeUserId) {
        return findById(id).filter(lead -> assigneeUserId.equals(lead.getAssignedUserId())).map(lead -> {
            updateLocks.add(id);
            lockLog.add("update:" + id.getValue());
            return lead;
        });
    }

    @Override
    public List<LeadCycle> findCycles(Collection<OwnerLeadStatus> statuses, String assigneeUserId) {
        return cycles(statuses, Optional.of(assigneeUserId));
    }

    @Override
    public List<LeadCycle> findCyclesOf(Collection<OwnerLeadId> ids, Collection<OwnerLeadStatus> statuses,
                                        Optional<String> assigneeUserId) {
        Set<String> wanted = ids.stream().map(OwnerLeadId::getValue).collect(Collectors.toSet());
        return cycles(statuses, assigneeUserId).stream().filter(cycle -> wanted.contains(cycle.leadId())).toList();
    }

    private List<LeadCycle> cycles(Collection<OwnerLeadStatus> statuses, Optional<String> assigneeUserId) {
        return leads.values().stream().filter(lead -> statuses.contains(lead.getStatus()))
                .filter(lead -> assigneeUserId.isEmpty() || assigneeUserId.get().equals(lead.getAssignedUserId()))
                .map(lead -> new LeadCycle(lead.getId().getValue(), lead.getIntentCycle(), lead.getStatus(),
                        lead.getAssignedUserId(), lead.getRequestCode().getValue())).toList();
    }

    @Override
    public List<OwnerLead> findAllById(Collection<OwnerLeadId> ids) {
        return ids.stream()
                .map(leads::get)
                .filter(java.util.Objects::nonNull)
                .map(lead -> copy(lead, lead.getVersion()))
                .toList();
    }

    @Override
    public boolean existsByRequestCode(String requestCode) {
        return byRequestCode(requestCode).isPresent();
    }

    /** Test helper: the stored lead with this request code. */
    public Optional<OwnerLead> byRequestCode(String requestCode) {
        return leads.values().stream()
                .filter(lead -> lead.getRequestCode().getValue().equals(requestCode))
                .findFirst()
                .map(lead -> copy(lead, lead.getVersion()));
    }

    /**
     * Matches the current intent: this fake keeps no requirement history, so after a change it differs from the
     * adapter, which matches the intent the owner sent (covered on PostgreSQL).
     */
    @Override
    public Optional<OwnerLead> findRecentSameSubmission(String phoneNormalized, OwnerLeadIntent intent,
                                                        String wardCode, String addressKey,
                                                        Instant createdAtOrAfter) {
        return leads.values().stream()
                .filter(lead -> lead.getPhone().getValue().equals(phoneNormalized))
                .filter(lead -> lead.getIntent() == intent)
                .filter(lead -> lead.getWardCode().equals(wardCode))
                .filter(lead -> lead.getAddressKey().equals(addressKey))
                .filter(lead -> !lead.getCreatedAt().isBefore(createdAtOrAfter))
                .max(Comparator.comparing(OwnerLead::getCreatedAt))
                .map(lead -> copy(lead, lead.getVersion()));
    }

    @Override
    public List<OwnerLeadId> findOpenIdsByPhone(String phoneNormalized) {
        return new ArrayList<>(leads.values().stream()
                .filter(lead -> lead.getPhone().getValue().equals(phoneNormalized))
                .filter(lead -> lead.getStatus().isOpen())
                .map(OwnerLead::getId)
                .toList());
    }

    @Override
    public PageResult<OwnerLead> search(LeadSearchCriteria criteria, int page, int size) {
        List<OwnerLead> matching = leads.values().stream()
                .filter(lead -> criteria.assignedUserId().map(user -> user.equals(lead.getAssignedUserId())).orElse(true))
                .filter(lead -> criteria.statuses().isEmpty() || criteria.statuses().contains(lead.getStatus()))
                .filter(lead -> criteria.wardCode().map(ward -> ward.equals(lead.getWardCode())).orElse(true))
                .filter(lead -> criteria.requestCode()
                        .map(code -> code.equals(lead.getRequestCode().getValue())).orElse(true))
                .sorted(overdueFirstThenNewest(criteria.overdueAsOf()))
                .toList();
        List<OwnerLead> items = matching.stream()
                .skip((long) page * size)
                .limit(size)
                .map(lead -> copy(lead, lead.getVersion()))
                .toList();
        return new PageResult<>(items, page, size, matching.size());
    }

    /** The order of the real adapter (acquisition-owner-lead-queue-ui DS-D7). */
    private static Comparator<OwnerLead> overdueFirstThenNewest(Instant asOf) {
        Comparator<OwnerLead> longestOverdue = Comparator.comparing(lead -> isOverdue(lead, asOf)
                ? lead.getNextActionAt() : Instant.MAX);
        Comparator<OwnerLead> newest = Comparator.comparing(lead -> isOverdue(lead, asOf)
                ? Instant.MAX : lead.getCreatedAt());
        return longestOverdue.thenComparing(newest.reversed())
                .thenComparing(lead -> lead.getId().getValue(), Comparator.reverseOrder());
    }

    private static boolean isOverdue(OwnerLead lead, Instant asOf) {
        return lead.getNextActionAt() != null && !lead.getNextActionAt().isAfter(asOf);
    }

    private static OwnerLead copy(OwnerLead lead, Long version) {
        return OwnerLead.load(lead.getId(), lead.getRequestCode(), lead.getStatus(), lead.getIntent(),
                lead.getSource(), lead.getContactName(), lead.getPhone(), lead.getEmail(), lead.getProvinceCode(),
                lead.getProvinceName(), lead.getWardCode(), lead.getWardName(), lead.getAddressDetail(),
                lead.getAddressKey(), lead.getGeoPoint(), lead.getPropertyType(), lead.getAskingPrice(),
                lead.getAvailableFrom(), lead.getNotes(), lead.getPreferredCallbackTime(), lead.getConsentRecordId(),
                lead.getSubmissionSnapshot(), lead.getAssignedUserId(), lead.getNextActionAt(),
                lead.getDuplicateOfLeadId(), lead.getCloseReason(), lead.getCreatedAt(), lead.getUpdatedAt(), version,
                lead.getIntentCycle());
    }
}
