package vn.sunvibe.property.core.infrastructure.persistence.repository.intake;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.OwnerProofEntity;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Spring Data access to owner proofs, used by its adapter only. */
@Repository
public interface OwnerProofJpaRepository extends JpaRepository<OwnerProofEntity, String> {

    @Query(value = "select id from inventory_owner_proofs where id = :id for no key update", nativeQuery = true)
    Optional<String> lockForUpdate(@Param("id") String id);

    /** {@link #lockForUpdate}, or empty when somebody holds the row. */
    @Query(value = "select id from inventory_owner_proofs where id = :id for no key update skip locked", nativeQuery = true)
    Optional<String> tryLockForUpdate(@Param("id") String id);

    Optional<OwnerProofEntity> findByIntakeIdAndWithdrawnAtIsNullAndVoidedAtIsNull(String intakeId);

    List<OwnerProofEntity> findByIntakeIdInAndWithdrawnAtIsNullAndVoidedAtIsNull(Collection<String> intakeIds);

    boolean existsByIntakeIdAndPartyIdIsNotNull(String intakeId);

    boolean existsByPartyIdAndOwnerCheckAndCancelledAtIsNull(String partyId, OwnerCheckState ownerCheck);

    boolean existsByPartyIdAndWithdrawnAtIsNullAndVoidedAtIsNullAndIdNot(String partyId, String exceptId);

    @Query("select distinct p.partyId from OwnerProofEntity p where p.leadId = :leadId and p.partyId is not null"
            + " and p.withdrawnAt is null and p.voidedAt is null")
    List<String> findRecordsInForceOnLead(@Param("leadId") String leadId);

    Optional<OwnerProofEntity> findFirstByIntakeIdAndPartyIdIsNotNullOrderByRecordedAtDescIdDesc(String intakeId);

    Optional<OwnerProofEntity> findFirstByLeadIdAndPartyIdIsNotNullOrderByRecordedAtDescIdDesc(String leadId);

    @Query("select min(p.ownerCheckAt) from OwnerProofEntity p where p.partyId = :partyId"
            + " and p.ownerCheck = vn.sunvibe.property.core.domain.model.intake.OwnerCheckState.DONE and p.cancelledAt is null"
            + " and p.ownerCheckByUserId not in :userIds")
    Optional<Instant> findFirstCheckNotBy(@Param("partyId") String partyId, @Param("userIds") Collection<String> userIds);

    Optional<OwnerProofEntity> findByIdAndLeadId(String id, String leadId);

    @Query("select max(p.withdrawnAt) from OwnerProofEntity p where p.leadId = :leadId and p.userId is not null")
    Optional<Instant> findLatestAccountWithdrawal(@Param("leadId") String leadId);

    @Query("select p.leadId as leadId, max(p.withdrawnAt) as latestAt from OwnerProofEntity p where p.leadId in :leadIds"
            + " and p.userId is not null and p.withdrawnAt is not null group by p.leadId")
    List<LeadTimeRow> findLatestAccountWithdrawals(@Param("leadIds") Collection<String> leadIds);

    boolean existsByLeadIdAndPartyIdIsNotNull(String leadId);

    List<OwnerProofEntity> findByPartyId(String partyId);

    long countByRecordedByUserIdAndOwnerCheck(String recordedByUserId, OwnerCheckState ownerCheck);

    @Query("select count(distinct p.intakeId) from OwnerProofEntity p where p.fileReference = :fileReference"
            + " and p.intakeId <> :intakeId")
    long countOtherIntakes(@Param("fileReference") String fileReference, @Param("intakeId") String intakeId);

    Optional<OwnerProofEntity> findByRequestId(String requestId);

    /** Evidence on paper is placed by the time it was recorded: it has no confirmation time until it is accepted. */
    @Query("select p from OwnerProofEntity p where p.leadId = :leadId order by coalesce(p.recordedAt, p.confirmedAt), p.id")
    List<OwnerProofEntity> findByLeadId(@Param("leadId") String leadId);

    @Query("select p from OwnerProofEntity p where p.leadId in :leadIds"
            + " order by p.leadId, coalesce(p.recordedAt, p.confirmedAt), p.id")
    List<OwnerProofEntity> findByLeadIds(@Param("leadIds") Collection<String> leadIds);

    List<OwnerProofEntity> findByIdIn(Collection<String> ids);

    @Query("select p from OwnerProofEntity p where p.leadId in :leadIds"
            + " and p.ownerCheck = vn.sunvibe.property.core.domain.model.intake.OwnerCheckState.DONE and p.cancelledAt is null"
            + " order by p.leadId, coalesce(p.recordedAt, p.confirmedAt), p.id")
    List<OwnerProofEntity> findAcceptedByLeadIds(@Param("leadIds") Collection<String> leadIds);

    List<OwnerProofEntity> findByUserIdOrderByConfirmedAtAscIdAsc(String userId);

    @Query("select p from OwnerProofEntity p, OwnerRequestEntity r where r.id = p.requestId"
            + " and r.createdByUserId = :creator order by p.confirmedAt, p.id")
    List<OwnerProofEntity> findByRequestCreator(@Param("creator") String creator);

    /** The latest time of something on a lead, of a read about several leads. */
    interface LeadTimeRow {

        String getLeadId();

        Instant getLatestAt();
    }
}
