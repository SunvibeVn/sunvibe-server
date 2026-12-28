package vn.sunvibe.property.core.infrastructure.persistence.adapter;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vn.sunvibe.property.core.domain.model.ownership.PropertyOwnership;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.property.vo.PropertyId;
import vn.sunvibe.property.core.domain.repository.PropertyOwnershipDomainRepository;
import vn.sunvibe.property.core.infrastructure.persistence.mapper.manual.PropertyOwnershipEntityMapper;
import vn.sunvibe.property.core.infrastructure.persistence.repository.PropertyOwnershipJpaRepository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/**
 * Repository Implementation - PropertyOwnershipRepositoryAdapter
 * <p>
 * Implements the domain PropertyOwnershipDomainRepository: maps the PropertyOwnership domain model to
 * PropertyOwnershipEntity and saves it, and verifies and counts the rows of a landlord record.
 */
@Service
@RequiredArgsConstructor
public class PropertyOwnershipRepositoryAdapter implements PropertyOwnershipDomainRepository {

    private static final int HOMES_OF_A_STATEMENT = 250;

    private final PropertyOwnershipJpaRepository jpaRepository;
    private final PropertyOwnershipEntityMapper mapper;

    @Override
    public void save(PropertyOwnership ownership) {
        if (ownership == null) {
            throw new IllegalArgumentException("PropertyOwnership cannot be null");
        }
        var entity = mapper.toEntity(ownership);
        jpaRepository.save(entity);
    }

    @Override
    public void verifyOwner(PropertyId propertyId, LandlordPartyId party, LocalDate today) {
        int rows = jpaRepository.verifyOwner(propertyId.getValue(), party.getValue(), today);
        if (rows != 1) {
            throw new IllegalStateException("A home of a landlord record must have one OWNER row of that record, not " + rows + ".");
        }
    }

    @Override
    public void unverifyOwner(PropertyId propertyId, LandlordPartyId party, LocalDate today) {
        jpaRepository.unverifyOwner(propertyId.getValue(), party.getValue(), today);
    }

    @Override
    public void unverifyHomesOf(LandlordPartyId party, LocalDate today) {
        jpaRepository.lockHomesOf(party.getValue(), today);
        jpaRepository.unverifyHomesOf(party.getValue(), today);
    }

    @Override
    public void verifyOwners(Collection<String> propertyIds, LandlordPartyId party, LocalDate today) {
        if (propertyIds.isEmpty()) {
            return;
        }
        jpaRepository.lockHomesOf(party.getValue(), today);
        List<String> homes = List.copyOf(propertyIds);
        for (int from = 0; from < homes.size(); from += HOMES_OF_A_STATEMENT) {
            jpaRepository.verifyOwners(homes.subList(from, Math.min(homes.size(), from + HOMES_OF_A_STATEMENT)), party.getValue(), today);
        }
    }

    @Override
    public long countHomesOf(LandlordPartyId party, LocalDate today) {
        return jpaRepository.countHomesOf(party.getValue(), today);
    }
}
