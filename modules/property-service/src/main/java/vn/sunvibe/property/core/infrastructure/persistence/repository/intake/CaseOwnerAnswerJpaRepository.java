package vn.sunvibe.property.core.infrastructure.persistence.repository.intake;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.CaseOwnerAnswerEntity;

import java.util.Collection;
import java.util.List;

/** Spring Data access to the answers about two owners, used by its adapter only. */
@Repository
public interface CaseOwnerAnswerJpaRepository extends JpaRepository<CaseOwnerAnswerEntity, Long> {

    List<CaseOwnerAnswerEntity> findByCaseIdInOrderByAnsweredAtAscIdAsc(Collection<String> caseIds);

    @Query("select count(a) > 0 from CaseOwnerAnswerEntity a where a.waitingPartyId = :partyId or a.otherPartyId = :partyId"
            + " or a.targetPartyId = :partyId")
    boolean existsNaming(@Param("partyId") String partyId);
}
