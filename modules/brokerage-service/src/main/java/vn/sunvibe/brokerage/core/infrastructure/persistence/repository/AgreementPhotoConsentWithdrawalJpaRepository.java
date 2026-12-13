package vn.sunvibe.brokerage.core.infrastructure.persistence.repository;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import vn.sunvibe.brokerage.core.infrastructure.persistence.entity.AgreementPhotoConsentWithdrawalEntity;

import java.util.List;

/** Spring Data JPA Repository - the photo permission withdrawal records of the agreements (E05-S9a spec S9a-D7). */
public interface AgreementPhotoConsentWithdrawalJpaRepository
        extends JpaRepository<AgreementPhotoConsentWithdrawalEntity, String> {

    /** The agreement's records, newest recorded first, then the greater id; one statement on its index. */
    List<AgreementPhotoConsentWithdrawalEntity> findByAgreementIdOrderByRecordedAtDescIdDesc(String agreementId,
                                                                                             Limit limit);
}
