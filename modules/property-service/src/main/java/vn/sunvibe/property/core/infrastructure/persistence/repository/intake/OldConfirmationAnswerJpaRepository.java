package vn.sunvibe.property.core.infrastructure.persistence.repository.intake;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.OldConfirmationAnswerEntity;

import java.util.List;

/** Spring Data access to the answers about old confirmations, used by its adapter only. */
@Repository
public interface OldConfirmationAnswerJpaRepository extends JpaRepository<OldConfirmationAnswerEntity, Long> {

    List<OldConfirmationAnswerEntity> findByLeadIdOrderByRecordedAtAscIdAsc(String leadId);
}
