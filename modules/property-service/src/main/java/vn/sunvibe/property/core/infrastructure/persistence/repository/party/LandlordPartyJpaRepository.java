package vn.sunvibe.property.core.infrastructure.persistence.repository.party;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.sunvibe.property.core.domain.model.party.LandlordStandingFacts;
import vn.sunvibe.property.core.infrastructure.persistence.entity.party.LandlordPartyEntity;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Spring Data access to landlord records, used by its adapter only. */
@Repository
public interface LandlordPartyJpaRepository extends JpaRepository<LandlordPartyEntity, String> {

    /**
     * Native and scalar, as for intake rows: PESSIMISTIC_WRITE takes FOR UPDATE, which blocks the key-share lock of a
     * row that names the record, and an entity could outlive the lock with an old state.
     */
    @Query(value = "select id from landlord_parties where id = :id for no key update", nativeQuery = true)
    Optional<String> lockForUpdate(@Param("id") String id);

    /** {@link #lockForUpdate}, or empty when somebody holds the row. */
    @Query(value = "select id from landlord_parties where id = :id for no key update skip locked", nativeQuery = true)
    Optional<String> tryLockForUpdate(@Param("id") String id);

    /** Scalar for the same reason; it holds off {@link #lockForUpdate} and shares the row with its own kind. */
    @Query(value = "select id from landlord_parties where id = :id for share", nativeQuery = true)
    Optional<String> lockForShare(@Param("id") String id);

    /** A projection: a set read of units loads no name and no pending value. */
    @Query("select new vn.sunvibe.property.core.domain.model.party.LandlordStandingFacts(p.id, p.state, p.stops,"
            + " case when p.recheckSince is null then false else true end, p.phone,"
            + " case when p.discardedAt is null then false else true end) from LandlordPartyEntity p where p.id in :ids")
    List<LandlordStandingFacts> findStandings(@Param("ids") Collection<String> ids);

    Optional<LandlordPartyEntity> findByPhoneAndDiscardedAtIsNull(String phone);

    Optional<LandlordPartyEntity> findByPendingPhone(String pendingPhone);

    long countByPhoneAndDiscardedAtIsNotNull(String phone);
}
