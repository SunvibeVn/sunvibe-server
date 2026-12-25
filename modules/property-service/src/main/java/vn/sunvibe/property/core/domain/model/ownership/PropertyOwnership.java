package vn.sunvibe.property.core.domain.model.ownership;

import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.property.vo.PropertyId;
import vn.sunvibe.shared.time.AppClock;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Domain Model - PropertyOwnership (Aggregate Root)
 * <p>
 * Links its holder to a property (property-units BR-9): a user, or the record of a landlord without an account
 * (property-create paper-owner spec 4.3), never both. It is a record of its own, not a role: revoking the OWNER role
 * does not touch it (property-units BR-11). Two kinds are written, both OWNER, valid from the creation of the property,
 * with no end date: UNVERIFIED for a user (property-units BR-10), VERIFIED for a record. The user is held by id only;
 * auth-service owns the user. An ownership is immutable: only the repository verifies the row of a record.
 */
public final class PropertyOwnership {

    private final PropertyOwnershipId id;
    private final PropertyId propertyId;
    private final String userId;           // null = the holder is a landlord record
    private final LandlordPartyId partyId; // null = the holder is a user
    private final OwnershipRelationType relationType;
    private final OwnershipVerificationState verificationState;
    private final LocalDate validFrom;
    private final LocalDate validTo;        // null = no end
    private final Instant createdAt;

    // Invariants: all fields set except validTo and one of the two holders, userId not blank, validTo not before validFrom.
    private PropertyOwnership(PropertyOwnershipId id, PropertyId propertyId, String userId, LandlordPartyId partyId,
                              OwnershipRelationType relationType, OwnershipVerificationState verificationState,
                              LocalDate validFrom, LocalDate validTo, Instant createdAt) {
        this.id = required(id, "Ownership id");
        this.propertyId = required(propertyId, "Property id");
        if (partyId == null && (userId == null || userId.isBlank())) {
            throw new IllegalArgumentException("User id or landlord record is required.");
        }
        if (partyId != null && userId != null) {
            throw new IllegalArgumentException("An ownership names a user or a landlord record, not both.");
        }
        this.userId = userId;
        this.partyId = partyId;
        this.relationType = required(relationType, "Relation type");
        this.verificationState = required(verificationState, "Verification state");
        this.validFrom = required(validFrom, "Valid from");
        if (validTo != null && validTo.isBefore(validFrom)) {
            throw new IllegalArgumentException("Valid to must not be before valid from.");
        }
        this.validTo = validTo;
        this.createdAt = required(createdAt, "Created at");
    }

    // ==================== Factory Methods ====================

    /**
     * The ownership of an account (property-units BR-10): the user is OWNER, UNVERIFIED, valid from the given day, with
     * no end.
     */
    public static PropertyOwnership createUnverifiedOwner(PropertyId propertyId, String userId, LocalDate validFrom) {
        return new PropertyOwnership(PropertyOwnershipId.generate(), propertyId, userId, null,
                OwnershipRelationType.OWNER, OwnershipVerificationState.UNVERIFIED, validFrom, null,
                AppClock.currentUTC());
    }

    /**
     * The ownership of a landlord record whose paper a checker accepted (property-create paper-owner spec 4.3): OWNER,
     * VERIFIED, valid from the given day, with no end.
     */
    public static PropertyOwnership createVerifiedOwner(PropertyId propertyId, LandlordPartyId party,
                                                        LocalDate validFrom) {
        return new PropertyOwnership(PropertyOwnershipId.generate(), propertyId, null, required(party, "Landlord record"),
                OwnershipRelationType.OWNER, OwnershipVerificationState.VERIFIED, validFrom, null,
                AppClock.currentUTC());
    }

    /**
     * Load the ownership of a user from database (reconstruct).
     */
    public static PropertyOwnership load(PropertyOwnershipId id, PropertyId propertyId, String userId,
                                         OwnershipRelationType relationType,
                                         OwnershipVerificationState verificationState,
                                         LocalDate validFrom, LocalDate validTo, Instant createdAt) {
        return load(id, propertyId, userId, null, relationType, verificationState, validFrom, validTo, createdAt);
    }

    /**
     * Load from database (reconstruct): exactly one of the user and the landlord record is set.
     */
    public static PropertyOwnership load(PropertyOwnershipId id, PropertyId propertyId, String userIdOrNull,
                                         LandlordPartyId partyIdOrNull, OwnershipRelationType relationType,
                                         OwnershipVerificationState verificationState,
                                         LocalDate validFrom, LocalDate validTo, Instant createdAt) {
        return new PropertyOwnership(id, propertyId, userIdOrNull, partyIdOrNull, relationType, verificationState,
                validFrom, validTo, createdAt);
    }

    // ==================== Getters ====================

    public PropertyOwnershipId getId() {
        return id;
    }

    public PropertyId getPropertyId() {
        return propertyId;
    }

    /** Null when the holder is a landlord record. */
    public String getUserId() {
        return userId;
    }

    public LandlordPartyId getPartyIdOrNull() {
        return partyId;
    }

    public OwnershipRelationType getRelationType() {
        return relationType;
    }

    public OwnershipVerificationState getVerificationState() {
        return verificationState;
    }

    public LocalDate getValidFrom() {
        return validFrom;
    }

    public LocalDate getValidTo() {
        return validTo;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    private static <T> T required(T value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " is required.");
        }
        return value;
    }
}
