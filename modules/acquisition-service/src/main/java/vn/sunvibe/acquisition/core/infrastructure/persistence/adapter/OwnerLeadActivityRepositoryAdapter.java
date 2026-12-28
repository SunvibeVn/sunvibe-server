package vn.sunvibe.acquisition.core.infrastructure.persistence.adapter;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivity;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;
import vn.sunvibe.acquisition.core.domain.repository.LeadActivitySlice;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadActivityDomainRepository;
import vn.sunvibe.acquisition.core.infrastructure.persistence.mapper.manual.OwnerLeadActivityEntityMapper;
import vn.sunvibe.acquisition.core.infrastructure.persistence.repository.OwnerLeadActivityJpaRepository;
import vn.sunvibe.acquisition.core.infrastructure.persistence.repository.OwnerLeadActivityJpaRepository.CountedActivity;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Repository Implementation - OwnerLeadActivityRepositoryAdapter
 * <p>
 * Implements the domain OwnerLeadActivityDomainRepository. The history is insert-only, so this adapter offers no way
 * to update or delete an activity.
 */
@Service
@RequiredArgsConstructor
public class OwnerLeadActivityRepositoryAdapter implements OwnerLeadActivityDomainRepository {

    private final OwnerLeadActivityJpaRepository jpaRepository;
    private final OwnerLeadActivityEntityMapper mapper;

    @Override
    public void save(OwnerLeadActivity activity) {
        if (activity == null) {
            throw new IllegalArgumentException("OwnerLeadActivity cannot be null");
        }
        jpaRepository.save(mapper.toEntity(activity));
    }

    @Override
    public Optional<OwnerLeadActivity> findById(long id) {
        return jpaRepository.findById(id).map(mapper::toDomain);
    }

    @Override
    public LeadActivitySlice findNewestFirst(OwnerLeadId leadId, Long beforeIdOrNull, int limit) {
        String lead = leadId.getValue();
        List<CountedActivity> rows = beforeIdOrNull == null
                ? jpaRepository.findNewest(lead, Limit.of(limit))
                : jpaRepository.findByIdAndLeadId(beforeIdOrNull, lead)
                        .map(cursor -> jpaRepository.findNewestAfterRow(lead, cursor.getOccurredAt(), cursor.getId(),
                                Limit.of(limit)))
                        .orElseGet(List::of);
        // Without a row there is no row number a later commit could shift, so a second statement is fine
        long total = rows.isEmpty() ? jpaRepository.countByLeadId(lead) : rows.get(0).getTotal();
        return new LeadActivitySlice(rows.stream().map(row -> mapper.toDomain(row.getActivity())).toList(), total);
    }

    @Override
    public Map<OwnerLeadId, Instant> findLatestOccurredAt(Collection<OwnerLeadId> leadIds) {
        if (leadIds.isEmpty()) {
            return Map.of();
        }
        return jpaRepository.findLatestOccurredAtPerLead(values(leadIds)).stream()
                .collect(Collectors.toMap(latest -> OwnerLeadId.of(latest.getLeadId()),
                        OwnerLeadActivityJpaRepository.LatestActivity::getLatest));
    }

    @Override
    public Optional<Instant> findLatestOccurredAtOfStatus(OwnerLeadId leadId, OwnerLeadStatus toStatus) {
        return Optional.ofNullable(jpaRepository.findLatestOccurredAtOfStatus(leadId.getValue(), toStatus));
    }

    @Override
    public Set<String> findStaffIds(OwnerLeadId leadId) {
        return Set.copyOf(jpaRepository.findStaffIds(leadId.getValue()));
    }

    @Override
    public Map<OwnerLeadId, Set<String>> findAssigneeIds(Collection<OwnerLeadId> leadIds) {
        Map<OwnerLeadId, Set<String>> assignees = new HashMap<>();
        for (OwnerLeadActivityJpaRepository.AssigneeMove move : jpaRepository.findAssigneeMoves(values(leadIds))) {
            Set<String> ofLead = assignees.computeIfAbsent(OwnerLeadId.of(move.getLeadId()), id -> new HashSet<>());
            if (move.getFromAssigneeId() != null) {
                ofLead.add(move.getFromAssigneeId());
            }
            if (move.getToAssigneeId() != null) {
                ofLead.add(move.getToAssigneeId());
            }
        }
        return assignees;
    }

    @Override
    public List<OwnerLeadActivity> findNewWork(Instant after, Instant upTo, int limit) {
        return jpaRepository.findNewWork(after, upTo, limit).stream().map(mapper::toDomain).toList();
    }

    private static List<String> values(Collection<OwnerLeadId> leadIds) {
        return leadIds.stream().map(OwnerLeadId::getValue).toList();
    }
}
