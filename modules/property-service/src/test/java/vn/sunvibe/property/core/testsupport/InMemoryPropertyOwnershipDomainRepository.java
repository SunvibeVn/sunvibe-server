package vn.sunvibe.property.core.testsupport;

import vn.sunvibe.property.core.domain.model.ownership.PropertyOwnership;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.property.vo.PropertyId;
import vn.sunvibe.property.core.domain.repository.PropertyOwnershipDomainRepository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Keeps saved ownerships in a list. */
public class InMemoryPropertyOwnershipDomainRepository implements PropertyOwnershipDomainRepository {

    private final List<PropertyOwnership> saved = new ArrayList<>();

    public List<PropertyOwnership> saved() {
        return saved;
    }

    @Override
    public void save(PropertyOwnership ownership) {
        saved.add(ownership);
    }

    @Override
    public void verifyOwner(PropertyId propertyId, LandlordPartyId party, LocalDate today) {
        throw new UnsupportedOperationException("Not used by a unit test yet.");
    }

    @Override
    public void unverifyOwner(PropertyId propertyId, LandlordPartyId party, LocalDate today) {
        throw new UnsupportedOperationException("Not used by a unit test yet.");
    }

    @Override
    public void unverifyHomesOf(LandlordPartyId party, LocalDate today) {
        throw new UnsupportedOperationException("Not used by a unit test yet.");
    }

    @Override
    public void verifyOwners(Collection<String> propertyIds, LandlordPartyId party, LocalDate today) {
        throw new UnsupportedOperationException("Not used by a unit test yet.");
    }

    @Override
    public long countHomesOf(LandlordPartyId party, LocalDate today) {
        throw new UnsupportedOperationException("Not used by a unit test yet.");
    }
}
