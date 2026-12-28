package vn.sunvibe.brokerage.core.infrastructure.persistence.repository;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.sunvibe.brokerage.core.infrastructure.persistence.entity.AgreementPhotoConsentWithdrawalEntity;

import java.util.List;

/** Spring Data JPA Repository - the photo permission withdrawal records of the agreements (E05-S9b spec S9b-D7). */
public interface AgreementPhotoConsentWithdrawalJpaRepository
        extends JpaRepository<AgreementPhotoConsentWithdrawalEntity, String> {

    /** The agreement's records, newest recorded first, then the greater id; one statement on its index. */
    @Query("select w from AgreementPhotoConsentWithdrawalEntity w where w.agreementId = :agreementId"
            + " order by w.recordedAt desc, w.id desc")
    List<AgreementPhotoConsentWithdrawalEntity> findNewest(@Param("agreementId") String agreementId, Pageable page);
}
