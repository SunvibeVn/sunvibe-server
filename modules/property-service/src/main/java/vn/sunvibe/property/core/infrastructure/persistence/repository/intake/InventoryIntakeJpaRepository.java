package vn.sunvibe.property.core.infrastructure.persistence.repository.intake;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.repository.LinkedPlaceRow;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.InventoryIntakeEntity;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Spring Data access to intake rows, used by its adapter only. */
@Repository
public interface InventoryIntakeJpaRepository extends JpaRepository<InventoryIntakeEntity, String> {

    /** A projection: the selection and the other JSON columns of a row stay unread. */
    String LINKED_PLACES = "select new vn.sunvibe.property.core.domain.repository.LinkedPlaceRow(i.id, i.leadId, i.sourceChecklistId,"
            + " i.resultPropertyId, i.wardCode, i.assetType, i.addressNorm, i.latitude, i.longitude) from InventoryIntakeEntity i"
            + " where i.status = vn.sunvibe.property.core.domain.model.intake.IntakeStatus.COMPLETED"
            + " and i.targetMode = vn.sunvibe.property.core.domain.model.intake.TargetMode.LINK";

    /**
     * The row lock of an intake command (property-create intake spec 5.3): native and scalar, because PESSIMISTIC_WRITE takes FOR UPDATE, which
     * blocks the key-share lock of an FK insert, and an entity could outlive the lock with an old state.
     */
    @Query(value = "select id from inventory_intakes where id = :id for no key update", nativeQuery = true)
    Optional<String> lockForUpdate(@Param("id") String id);

    List<InventoryIntakeEntity> findByLeadIdOrderByIntakeNoAsc(String leadId);

    List<InventoryIntakeEntity> findByResultPropertyIdAndStatus(String resultPropertyId, IntakeStatus status);

    List<InventoryIntakeEntity> findByIdIn(Collection<String> ids);

    List<InventoryIntakeEntity> findByLeadIdInOrderByLeadIdAscIntakeNoAsc(Collection<String> leadIds);

    List<InventoryIntakeEntity> findByResultPropertyIdInAndStatus(Collection<String> resultPropertyIds, IntakeStatus status);

    List<InventoryIntakeEntity> findByWardCodeAndStatusNotIn(String wardCode, Collection<IntakeStatus> statuses);

    @Query(LINKED_PLACES + " and i.wardCode = :wardCode order by i.id")
    List<LinkedPlaceRow> findLinkedPlacesOfWard(@Param("wardCode") String wardCode);

    @Query(LINKED_PLACES + " and i.resultPropertyId in :propertyIds order by i.id")
    List<LinkedPlaceRow> findLinkedPlacesOfHomes(@Param("propertyIds") Collection<String> propertyIds);

    boolean existsByProofIdAndStatus(String proofId, IntakeStatus status);

    @Query("select coalesce(max(i.intakeNo), 0) + 1 from InventoryIntakeEntity i where i.leadId = :leadId")
    int nextIntakeNo(@Param("leadId") String leadId);
}
