package vn.sunvibe.brokerage.core.infrastructure.persistence.adapter;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawal;
import vn.sunvibe.brokerage.core.domain.repository.AgreementPhotoConsentWithdrawalDomainRepository;
import vn.sunvibe.brokerage.core.infrastructure.persistence.entity.AgreementPhotoConsentWithdrawalEntity;
import vn.sunvibe.brokerage.core.infrastructure.persistence.repository.AgreementPhotoConsentWithdrawalJpaRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;

import java.util.List;

/**
 * Repository Implementation - the photo permission withdrawal records (E05-S9b spec S9b-D7): the only writer of their
 * table, in the agreement's transaction. It only inserts, each record under a new ULID. No entity stays managed after a
 * call.
 */
@Service
@RequiredArgsConstructor
public class AgreementPhotoConsentWithdrawalRepositoryAdapter
        implements AgreementPhotoConsentWithdrawalDomainRepository {

    private final AgreementPhotoConsentWithdrawalJpaRepository jpaRepository;
    private final IdGenerator<String> ids;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public void record(String agreementId, PhotoConsentWithdrawal withdrawal) {
        entityManager.detach(jpaRepository.saveAndFlush(toEntity(agreementId, withdrawal)));
    }

    @Override
    public List<PhotoConsentWithdrawal> newestOf(String agreementId, int limit) {
        List<AgreementPhotoConsentWithdrawalEntity> entities =
                jpaRepository.findNewest(agreementId, PageRequest.of(0, limit));
        List<PhotoConsentWithdrawal> records = entities.stream()
                .map(AgreementPhotoConsentWithdrawalRepositoryAdapter::toDomain)
                .toList();
        entities.forEach(entityManager::detach);
        return records;
    }

    private AgreementPhotoConsentWithdrawalEntity toEntity(String agreementId, PhotoConsentWithdrawal withdrawal) {
        return AgreementPhotoConsentWithdrawalEntity.builder()
                .id(ids.generateId())
                .agreementId(agreementId)
                .withdrawalType(withdrawal.type())
                .reportedOn(withdrawal.reportedOn())
                .channel(withdrawal.channel())
                .source(withdrawal.source())
                .recordedBy(withdrawal.recordedByUserId())
                .recordedAt(withdrawal.recordedAt())
                .build();
    }

    /** A stored record outside the rules is a data fault; the message names no stored value (BR-17). */
    private static PhotoConsentWithdrawal toDomain(AgreementPhotoConsentWithdrawalEntity entity) {
        try {
            return new PhotoConsentWithdrawal(entity.getWithdrawalType(), entity.getReportedOn(), entity.getChannel(),
                    entity.getSource(), entity.getRecordedBy(), entity.getRecordedAt());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("A stored photo withdrawal breaks its rules.", e);
        }
    }
}
