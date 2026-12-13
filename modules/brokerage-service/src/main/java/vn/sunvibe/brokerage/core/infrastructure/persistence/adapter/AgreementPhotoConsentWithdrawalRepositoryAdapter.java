package vn.sunvibe.brokerage.core.infrastructure.persistence.adapter;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawal;
import vn.sunvibe.brokerage.core.domain.repository.AgreementPhotoConsentWithdrawalDomainRepository;
import vn.sunvibe.brokerage.core.infrastructure.persistence.entity.AgreementPhotoConsentWithdrawalEntity;
import vn.sunvibe.brokerage.core.infrastructure.persistence.repository.AgreementPhotoConsentWithdrawalJpaRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;

import java.util.List;

/**
 * Repository Implementation - the photo permission withdrawal records (E05-S9a spec S9a-D7): the only writer of their
 * table, in the agreement's transaction, each record under a new ULID. No entity stays managed after a call.
 */
@Service
@RequiredArgsConstructor
public class AgreementPhotoConsentWithdrawalRepositoryAdapter implements AgreementPhotoConsentWithdrawalDomainRepository {

    private final AgreementPhotoConsentWithdrawalJpaRepository jpaRepository;
    private final IdGenerator<String> ids;

    @PersistenceContext
    private EntityManager entityManager;

    /** Inserts and flushes, so a refused row fails here, in the command, never at its commit. */
    @Override
    public void record(String agreementId, PhotoConsentWithdrawal withdrawal) {
        AgreementPhotoConsentWithdrawalEntity saved = jpaRepository.saveAndFlush(
                AgreementPhotoConsentWithdrawalEntity.builder()
                        .id(ids.generateId())
                        .agreementId(agreementId)
                        .withdrawalType(withdrawal.type())
                        .reportedOn(withdrawal.reportedOn())
                        .channel(withdrawal.channel())
                        .source(withdrawal.source())
                        .recordedBy(withdrawal.recordedByUserId())
                        .recordedAt(withdrawal.recordedAt())
                        .build());
        entityManager.detach(saved);
    }

    @Override
    public List<PhotoConsentWithdrawal> newestOf(String agreementId, int limit) {
        List<AgreementPhotoConsentWithdrawalEntity> entities =
                jpaRepository.findByAgreementIdOrderByRecordedAtDescIdDesc(agreementId, Limit.of(limit));
        List<PhotoConsentWithdrawal> records = entities.stream()
                .map(AgreementPhotoConsentWithdrawalRepositoryAdapter::toDomain).toList();
        entities.forEach(entityManager::detach);
        return records;
    }

    /** A stored record is what staff entered and the CHECKs bound; it is read back as stored. */
    private static PhotoConsentWithdrawal toDomain(AgreementPhotoConsentWithdrawalEntity entity) {
        return new PhotoConsentWithdrawal(entity.getWithdrawalType(), entity.getReportedOn(), entity.getChannel(),
                entity.getSource(), entity.getRecordedBy(), entity.getRecordedAt());
    }
}
