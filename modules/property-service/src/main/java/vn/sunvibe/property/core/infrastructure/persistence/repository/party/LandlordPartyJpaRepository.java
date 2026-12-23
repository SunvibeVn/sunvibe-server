package vn.sunvibe.property.core.infrastructure.persistence.repository.party;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.sunvibe.property.core.infrastructure.persistence.entity.party.LandlordPartyEntity;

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

    Optional<LandlordPartyEntity> findByPhoneAndDiscardedAtIsNull(String phone);

    Optional<LandlordPartyEntity> findByPendingPhone(String pendingPhone);
}
