package vn.sunvibe.property.core.infrastructure.persistence.repository.party;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import vn.sunvibe.property.core.infrastructure.persistence.entity.party.LandlordPartyHistoryEntity;

import java.util.List;

/** Spring Data access to the history of landlord records, used by its adapter only. */
@Repository
public interface LandlordPartyHistoryJpaRepository extends JpaRepository<LandlordPartyHistoryEntity, Long> {

    List<LandlordPartyHistoryEntity> findByPartyIdOrderByOccurredAtAscIdAsc(String partyId);
}
