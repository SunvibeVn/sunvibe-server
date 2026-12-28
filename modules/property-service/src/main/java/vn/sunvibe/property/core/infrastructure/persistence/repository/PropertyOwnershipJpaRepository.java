package vn.sunvibe.property.core.infrastructure.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.sunvibe.property.core.infrastructure.persistence.entity.PropertyOwnershipEntity;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/**
 * Spring Data JPA Repository Interface - used by PropertyOwnershipRepositoryAdapter
 * (implementation of PropertyOwnershipDomainRepository).
 */
@Repository
public interface PropertyOwnershipJpaRepository extends JpaRepository<PropertyOwnershipEntity, String> {

    /** One statement, so the count of the rows it verified is the count of the rows that were there. */
    @Modifying(flushAutomatically = true)
    @Query("update PropertyOwnershipEntity o set o.verificationState ="
            + " vn.sunvibe.property.core.domain.model.ownership.OwnershipVerificationState.VERIFIED"
            + " where o.propertyId = :propertyId and o.partyId = :partyId"
            + " and o.relationType = vn.sunvibe.property.core.domain.model.ownership.OwnershipRelationType.OWNER"
            + " and o.validFrom <= :today and (o.validTo is null or o.validTo >= :today)")
    int verifyOwner(@Param("propertyId") String propertyId, @Param("partyId") String partyId, @Param("today") LocalDate today);

    @Modifying(flushAutomatically = true)
    @Query("update PropertyOwnershipEntity o set o.verificationState ="
            + " vn.sunvibe.property.core.domain.model.ownership.OwnershipVerificationState.UNVERIFIED"
            + " where o.propertyId = :propertyId and o.partyId = :partyId"
            + " and o.relationType = vn.sunvibe.property.core.domain.model.ownership.OwnershipRelationType.OWNER"
            + " and o.validFrom <= :today and (o.validTo is null or o.validTo >= :today)")
    void unverifyOwner(@Param("propertyId") String propertyId, @Param("partyId") String partyId, @Param("today") LocalDate today);

    @Modifying(flushAutomatically = true)
    @Query("update PropertyOwnershipEntity o set o.verificationState ="
            + " vn.sunvibe.property.core.domain.model.ownership.OwnershipVerificationState.VERIFIED"
            + " where o.propertyId in :propertyIds and o.partyId = :partyId"
            + " and o.relationType = vn.sunvibe.property.core.domain.model.ownership.OwnershipRelationType.OWNER"
            + " and o.validFrom <= :today and (o.validTo is null or o.validTo >= :today)")
    void verifyOwners(@Param("propertyIds") Collection<String> propertyIds, @Param("partyId") String partyId,
                      @Param("today") LocalDate today);

    /** An update alone would lock the rows in whatever order it finds them. */
    @Query(value = "select id from property_ownerships where party_id = :partyId and relation_type = 'OWNER'"
            + " and valid_from <= :today and (valid_to is null or valid_to >= :today) order by id for update", nativeQuery = true)
    List<String> lockHomesOf(@Param("partyId") String partyId, @Param("today") LocalDate today);

    @Modifying(flushAutomatically = true)
    @Query("update PropertyOwnershipEntity o set o.verificationState ="
            + " vn.sunvibe.property.core.domain.model.ownership.OwnershipVerificationState.UNVERIFIED"
            + " where o.partyId = :partyId"
            + " and o.relationType = vn.sunvibe.property.core.domain.model.ownership.OwnershipRelationType.OWNER"
            + " and o.validFrom <= :today and (o.validTo is null or o.validTo >= :today)")
    void unverifyHomesOf(@Param("partyId") String partyId, @Param("today") LocalDate today);

    /** A home with a second OWNER row of that day has no known owner, so it is none of theirs. */
    @Query("select count(o) from PropertyOwnershipEntity o where o.partyId = :partyId"
            + " and o.relationType = vn.sunvibe.property.core.domain.model.ownership.OwnershipRelationType.OWNER"
            + " and o.validFrom <= :today and (o.validTo is null or o.validTo >= :today)"
            + " and not exists (select other.id from PropertyOwnershipEntity other where other.propertyId = o.propertyId"
            + " and other.id <> o.id"
            + " and other.relationType = vn.sunvibe.property.core.domain.model.ownership.OwnershipRelationType.OWNER"
            + " and other.validFrom <= :today and (other.validTo is null or other.validTo >= :today))")
    long countHomesOf(@Param("partyId") String partyId, @Param("today") LocalDate today);
}
