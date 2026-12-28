package vn.sunvibe.property.core.infrastructure.persistence.adapter.intake;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import vn.sunvibe.property.core.domain.model.intake.OwnerWithdrawal;
import vn.sunvibe.property.core.domain.repository.OwnerWithdrawalDomainRepository;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.OwnerWithdrawalEntity;
import vn.sunvibe.property.core.infrastructure.persistence.mapper.manual.IntakeEntityMapper;
import vn.sunvibe.property.core.infrastructure.persistence.repository.intake.OwnerWithdrawalJpaRepository;
import vn.sunvibe.property.core.infrastructure.persistence.repository.intake.OwnerWithdrawalJpaRepository.LeadTimeRow;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** Repository Implementation - the withdrawals of one home. As for intake rows, no entity stays managed. */
@Service
@RequiredArgsConstructor
public class OwnerWithdrawalRepositoryAdapter implements OwnerWithdrawalDomainRepository {

    private final OwnerWithdrawalJpaRepository jpaRepository;
    private final IntakeEntityMapper mapper;

    @PersistenceContext
    private EntityManager entityManager;

    /** The caller draws the id, so the row is new by construction: persist, where a save would read it first. */
    @Override
    public void insert(OwnerWithdrawal withdrawal) {
        OwnerWithdrawalEntity row = mapper.toEntity(withdrawal);
        entityManager.persist(row);
        entityManager.flush();
        entityManager.detach(row);
    }

    @Override
    public List<OwnerWithdrawal> findNewestByLead(String leadId, int limit) {
        return jpaRepository.findByLeadIdOrderByRecordedAtDescIdDesc(leadId, Limit.of(limit)).stream().map(this::read).toList();
    }

    @Override
    public long countByLead(String leadId) {
        return jpaRepository.countByLeadId(leadId);
    }

    @Override
    public Optional<Instant> latestRecordedAt(String leadId) {
        return jpaRepository.findLatestRecordedAt(leadId);
    }

    @Override
    public Map<String, Instant> latestRecordedAt(Collection<String> leadIds) {
        return leadIds.isEmpty() ? Map.of() : jpaRepository.findLatestRecordedAtOf(leadIds).stream()
                .collect(Collectors.toMap(LeadTimeRow::getLeadId, LeadTimeRow::getLatestAt));
    }

    private OwnerWithdrawal read(OwnerWithdrawalEntity entity) {
        entityManager.detach(entity);
        return mapper.toDomain(entity);
    }
}
