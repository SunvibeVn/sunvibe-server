package vn.sunvibe.property.core.infrastructure.persistence.repository.party;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyHistoryType;
import vn.sunvibe.property.core.infrastructure.persistence.entity.party.LandlordPartyHistoryEntity;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Spring Data access to the history of landlord records, used by its adapter only. */
@Repository
public interface LandlordPartyHistoryJpaRepository extends JpaRepository<LandlordPartyHistoryEntity, Long> {

    List<LandlordPartyHistoryEntity> findByPartyIdOrderByOccurredAtAscIdAsc(String partyId);

    List<LandlordPartyHistoryEntity> findByPartyIdAndTypeOrderByOccurredAtDescIdDesc(String partyId, LandlordPartyHistoryType type,
                                                                                    Limit limit);

    long countByPartyIdAndType(String partyId, LandlordPartyHistoryType type);

    @Query("select max(h.occurredAt) from LandlordPartyHistoryEntity h where h.partyId = :partyId and h.type = :type")
    Optional<Instant> findLatestOfType(@Param("partyId") String partyId, @Param("type") LandlordPartyHistoryType type);

    @Query("select max(h.occurredAt) from LandlordPartyHistoryEntity h where h.partyId = :partyId and h.type in :types")
    Optional<Instant> findLatestOfTypes(@Param("partyId") String partyId, @Param("types") Collection<LandlordPartyHistoryType> types);

    boolean existsByPartyIdAndTypeIn(String partyId, Collection<LandlordPartyHistoryType> types);

    @Query("select max(h.occurredAt) from LandlordPartyHistoryEntity h where h.partyId = :partyId and h.type = :type"
            + " and h.proofId = :proofId")
    Optional<Instant> findLatestAbout(@Param("partyId") String partyId, @Param("type") LandlordPartyHistoryType type,
                                      @Param("proofId") String proofId);

    @Query("select distinct h.actorUserId from LandlordPartyHistoryEntity h where h.partyId = :partyId and h.type in :types"
            + " and h.occurredAt >= :since")
    Set<String> findActorsSince(@Param("partyId") String partyId, @Param("types") Collection<LandlordPartyHistoryType> types,
                                @Param("since") Instant since);
}
