package vn.sunvibe.acquisition.core.infrastructure.persistence.adapter;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadIntentChange;
import vn.sunvibe.acquisition.core.domain.repository.LeadIntentChangeSlice;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadIntentChangeDomainRepository;
import vn.sunvibe.acquisition.core.infrastructure.persistence.mapper.manual.OwnerLeadIntentChangeEntityMapper;
import vn.sunvibe.acquisition.core.infrastructure.persistence.repository.OwnerLeadIntentChangeJpaRepository;
import vn.sunvibe.acquisition.core.infrastructure.persistence.repository.OwnerLeadIntentChangeJpaRepository.CountedIntentChange;

import java.util.List;

/**
 * Repository Implementation - OwnerLeadIntentChangeRepositoryAdapter
 * <p>
 * Implements the domain OwnerLeadIntentChangeDomainRepository. The requirement history is insert-only, so this
 * adapter offers no way to update or delete a change.
 */
@Service
@RequiredArgsConstructor
public class OwnerLeadIntentChangeRepositoryAdapter implements OwnerLeadIntentChangeDomainRepository {

    private final OwnerLeadIntentChangeJpaRepository jpaRepository;
    private final OwnerLeadIntentChangeEntityMapper mapper;

    @Override
    public void save(OwnerLeadIntentChange change) {
        if (change == null) {
            throw new IllegalArgumentException("OwnerLeadIntentChange cannot be null");
        }
        jpaRepository.save(mapper.toEntity(change));
    }

    @Override
    public LeadIntentChangeSlice findNewest(OwnerLeadId leadId, int limit) {
        List<CountedIntentChange> rows = jpaRepository.findNewest(leadId.getValue(), Limit.of(limit));
        return new LeadIntentChangeSlice(rows.stream().map(row -> mapper.toDomain(row.getChange())).toList(),
                rows.isEmpty() ? 0 : rows.getFirst().getTotal());
    }

    @Override
    public List<OwnerLeadIntentChange> findBefore(OwnerLeadId leadId, int beforeCycle, int limit) {
        return jpaRepository.findByLeadIdAndNewIntentCycleLessThanOrderByNewIntentCycleDescIdDesc(leadId.getValue(),
                        beforeCycle, Limit.of(limit)).stream()
                .map(mapper::toDomain)
                .toList();
    }
}
