package vn.sunvibe.property.core.domain.repository;

import vn.sunvibe.property.core.domain.model.ownership.PropertyOwnership;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.property.vo.PropertyId;

import java.time.LocalDate;
import java.util.Collection;

/**
 * Domain Repository Interface - PropertyOwnershipDomainRepository
 * <p>
 * Implementation lives in the Infrastructure layer. Only what an intake writes is declared.
 */
public interface PropertyOwnershipDomainRepository {

    /**
     * Save an ownership.
     */
    void save(PropertyOwnership ownership);

    /**
     * Marks the one OWNER row of this landlord record on the home that is valid on that day as VERIFIED (property-create
     * paper-owner spec 4.3); a verified one stays so. Runs in the caller's transaction.
     *
     * @throws IllegalStateException when there is no such row or more than one; the caller's transaction must not commit
     */
    void verifyOwner(PropertyId propertyId, LandlordPartyId party, LocalDate today);

    /**
     * Marks the OWNER row of this landlord record on the home that is valid on that day as UNVERIFIED: nothing in force says any
     * more that the home is theirs. A row that names somebody else is never touched. Runs in the caller's transaction.
     */
    void unverifyOwner(PropertyId propertyId, LandlordPartyId party, LocalDate today);

    /**
     * The same for every OWNER row of this landlord record that is valid on that day. Takes their locks in the order of their
     * ids; the record is locked already, so no other command adds one.
     */
    void unverifyHomesOf(LandlordPartyId party, LocalDate today);

    /**
     * Marks the OWNER row of this landlord record on each of these homes that is valid on that day as VERIFIED; a home without
     * one is left alone. The locks and the caller are those of {@link #unverifyHomesOf}.
     */
    void verifyOwners(Collection<String> propertyIds, LandlordPartyId party, LocalDate today);

    /** How many homes have one OWNER row that is valid on that day, and it names this landlord record. */
    long countHomesOf(LandlordPartyId party, LocalDate today);
}
