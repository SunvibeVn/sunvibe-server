package vn.sunvibe.property.core.infrastructure.persistence.adapter.intake;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationAnswer;
import vn.sunvibe.property.core.domain.repository.OldConfirmationAnswerDomainRepository;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.OldConfirmationAnswerEntity;
import vn.sunvibe.property.core.infrastructure.persistence.mapper.manual.IntakeEntityMapper;
import vn.sunvibe.property.core.infrastructure.persistence.repository.intake.OldConfirmationAnswerJpaRepository;

import java.util.List;

/** Repository Implementation - the answers about old confirmations. As for intake rows, no entity stays managed. */
@Service
@RequiredArgsConstructor
public class OldConfirmationAnswerRepositoryAdapter implements OldConfirmationAnswerDomainRepository {

    private final OldConfirmationAnswerJpaRepository jpaRepository;
    private final IntakeEntityMapper mapper;

    @PersistenceContext
    private EntityManager entityManager;

    /** The caller draws the id, so the row is new by construction: persist, where a save would read it first. */
    @Override
    public void insert(OldConfirmationAnswer answer) {
        OldConfirmationAnswerEntity row = mapper.toEntity(answer);
        entityManager.persist(row);
        entityManager.flush();
        entityManager.detach(row);
    }

    @Override
    public List<OldConfirmationAnswer> findByLeadId(String leadId) {
        return jpaRepository.findByLeadIdOrderByRecordedAtAscIdAsc(leadId).stream().map(this::read).toList();
    }

    private OldConfirmationAnswer read(OldConfirmationAnswerEntity entity) {
        entityManager.detach(entity);
        return mapper.toDomain(entity);
    }
}
