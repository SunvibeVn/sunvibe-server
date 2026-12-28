package vn.sunvibe.property.core.infrastructure.persistence.adapter.intake;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.repository.CaseOwnerAnswerDomainRepository;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.CaseOwnerAnswerEntity;
import vn.sunvibe.property.core.infrastructure.persistence.mapper.manual.IntakeEntityMapper;
import vn.sunvibe.property.core.infrastructure.persistence.repository.intake.CaseOwnerAnswerJpaRepository;

import java.util.Collection;
import java.util.List;

/** Repository Implementation - the answers about two owners. As for intake rows, no entity stays managed. */
@Service
@RequiredArgsConstructor
public class CaseOwnerAnswerRepositoryAdapter implements CaseOwnerAnswerDomainRepository {

    private final CaseOwnerAnswerJpaRepository jpaRepository;
    private final IntakeEntityMapper mapper;

    @PersistenceContext
    private EntityManager entityManager;

    /** The caller draws the id, so the row is new by construction: persist, where a save would read it first. */
    @Override
    public void insert(CaseOwnerAnswer answer) {
        CaseOwnerAnswerEntity row = mapper.toEntity(answer);
        entityManager.persist(row);
        entityManager.flush();
        entityManager.detach(row);
    }

    @Override
    public List<CaseOwnerAnswer> findByCaseIds(Collection<String> caseIds) {
        return caseIds.isEmpty() ? List.of()
                : jpaRepository.findByCaseIdInOrderByAnsweredAtAscIdAsc(caseIds).stream().map(this::read).toList();
    }

    @Override
    public boolean namesRecord(String partyId) {
        return jpaRepository.existsNaming(partyId);
    }

    private CaseOwnerAnswer read(CaseOwnerAnswerEntity entity) {
        entityManager.detach(entity);
        return mapper.toDomain(entity);
    }
}
