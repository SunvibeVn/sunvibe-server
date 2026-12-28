package vn.sunvibe.property.core.domain.repository;

import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Scalar reads of properties and units for the intake (property-create intake spec 4.7, 4.10, 5.1). Plain values, never the
 * aggregates: an odd legacy row with an unknown code or status must not fail a whole ward, and no entity may stay managed.
 */
public interface InventoryReadRepository {

    /** One property as the intake reads it. Text columns are private: never logged. */
    record PropertyFacts(String id, String code, String title, String ownerId, String assetTypeOrNull, String layoutOrNull,
                         String wardCodeOrNull, String wardName, String street, String addressNormOrNull, Double latitude,
                         Double longitude, long version, String intakeIdOrNull) {

        @Override
        public String toString() {
            return "PropertyFacts[" + id + "]";
        }
    }

    /**
     * One ownership row of a property, its values as stored (brokerage-agreement BR-4, E05-S1). It names an account or a
     * landlord record (property-create paper-owner spec 4.3): one of {@code userId} and {@code partyId} is null.
     */
    record HoldingFacts(String userId, String relationType, String verificationState, String partyId) {

        /** Whom the row names. */
        public OwnerRef owner() {
            return userId != null ? OwnerRef.user(userId) : OwnerRef.party(partyId);
        }

        /** The relation and the verification only: a log line never carries an owner. */
        @Override
        public String toString() {
            return "HoldingFacts[" + relationType + ", " + verificationState + "]";
        }
    }

    /** One unit as the intake reads it. */
    record UnitFacts(String id, String propertyId, String code, String locationLabelOrNull, long version,
                     String availabilityState) {

        @Override
        public String toString() {
            return "UnitFacts[" + id + "]";
        }
    }

    Optional<PropertyFacts> property(String propertyId);

    List<UnitFacts> unitsOf(String propertyId);

    /** {@link #unitsOf} of each property in one statement, by property id; one without units is absent. */
    Map<String, List<UnitFacts>> unitsOfEach(Collection<String> propertyIds);

    List<UnitFacts> units(Collection<String> unitIds);

    /** Every property of a ward, whoever owns it: by {@code ward_code}, or by normalized name on a legacy row (property-create intake spec 4.10). */
    List<PropertyFacts> propertiesOfWard(String wardCode, String normalizedWardName);

    /**
     * The property with this code when this owner has it: an account by the user the property names, a landlord record as in
     * {@link #ownsNow}.
     */
    Optional<PropertyFacts> ownedByCode(OwnerRef owner, String propertyCode);

    /** A page of the owner's properties, by id; {@code q} is matched as an escaped substring of street and unit codes. */
    List<PropertyFacts> ownedPage(OwnerRef owner, String wardCodeOrNull, String qOrNull, int offset, int limit);

    long ownedCount(OwnerRef owner, String wardCodeOrNull, String qOrNull);

    /**
     * The homes of this landlord record, by code, on which some result names a proof that was withdrawn or that was made before
     * the record's last stop (property-create paper-owner spec 4.4). A later check may have brought such a home back.
     */
    List<PropertyFacts> homesWithEndedProof(String partyId, int stops, int limit);

    /**
     * When a home of this landlord record was stopped last: the latest withdrawal or correction of a proof that some lead's
     * latest result on a home names (property-create paper-owner spec 7.2).
     */
    Optional<Instant> latestStopOnHomes(String partyId);

    /**
     * Whether this owner holds the property today (property-create intake spec 4.7; SV-034): a user by an OWNER ownership row
     * valid today; a landlord record when the property names no user and its OWNER rows valid today are one, of this record
     * (property-create paper-owner spec 4.3).
     */
    boolean ownsNow(String propertyId, OwnerRef owner);

    /**
     * The owners with an OWNER ownership row valid on {@code today} on this property (brokerage-agreement BR-3 (e),
     * SV-215): the users first, sorted, each once; then a landlord record once per row that names it, so two rows of one
     * record are never read as a single owner (property-create paper-owner spec 4.3). A CO_OWNER or
     * AUTHORIZED_REPRESENTATIVE row does not count.
     */
    List<OwnerRef> currentOwners(String propertyId, LocalDate today);

    /**
     * Every {@code property_ownerships} row of this property valid on {@code today}, any relation and verification,
     * ordered by user, record and relation, the users first (brokerage-agreement BR-4, E05-S1).
     */
    List<HoldingFacts> holdingsOn(String propertyId, LocalDate today);

    /** The properties of these ids that exist, by id, in one statement; an empty input reads nothing. */
    List<PropertyFacts> properties(Collection<String> propertyIds);

    /**
     * {@link #currentOwners} of each property in one statement, in the same order; a property with none is absent. An empty
     * input reads nothing.
     */
    Map<String, List<OwnerRef>> currentOwnersOf(Collection<String> propertyIds, LocalDate today);

    /**
     * {@link #holdingsOn} of each property in one statement: per property that has any, its rows valid on {@code today},
     * in the same order; a property with none is absent. An empty input reads nothing.
     */
    Map<String, List<HoldingFacts>> holdingsOf(Collection<String> propertyIds, LocalDate today);

    /** The next number of an intake property code (A-3). */
    long nextIntakeCodeNumber();

    /**
     * One unit's profile (listing-publish E06-S2 spec E06S2-D12): the property's asset type, the catalog ward of the
     * property's ward code with its catalog province (all four null when the catalog lacks the code), and the unit's
     * rooms and area. Unpublished values: never logged.
     */
    record UnitProfileRow(String unitId, String assetTypeOrNull, String provinceCodeOrNull, String provinceNameOrNull,
                          String wardCodeOrNull, String wardNameOrNull, int bedrooms, int bathrooms, double areaSqm) {

        @Override
        public String toString() {
            return "UnitProfileRow[hidden]";
        }
    }

    /** The profile of each of these units that exists, by unit id, in one statement; an empty input reads nothing. */
    List<UnitProfileRow> unitProfiles(Collection<String> unitIds);
}
